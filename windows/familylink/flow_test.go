package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

const testID = "14c22f48-1234-4321-8523-123456789abc"

func cb(i int, kind, by string, amount int, rev int) string {
	id := "2025-02-14." + kind
	if kind == "note" {
		id = fmt.Sprintf("19d411a8-8d78-4a22-8f82-%012d", i)
	}
	return fmt.Sprintf(`{"id":"%s","kind":"%s","by":"%s","day":"2025-02-14","minute":525,"state":"done","detail":"","note":"模拟","amount":%d,"rev":%d,"op":"00000987-1234-4545-8a76-%012d","deleted":false}`, id, kind, by, amount, rev, i)
}
func (d *demo) batch(n int, rows ...string) string {
	return fmt.Sprintf(`{"family":"%s","epoch":"","cursor":%d,"changes":[%s]}`, d.r.Family, n, strings.Join(rows, ","))
}

type response struct {
	Family, Role string
	Cursor       int
	More         bool
	Items        []struct {
		By, Kind    string
		Amount, Rev int
	}
	Acks []struct {
		Ok       bool
		Accepted int
		Entry    struct {
			Amount, Rev int
			By          string
		}
	}
}

func parse(t *testing.T, b []byte) response {
	t.Helper()
	var got response
	if json.Unmarshal(b, &got) != nil {
		t.Fatal("invalid reply")
	}
	return got
}
func TestConcurrencyAndRetry(t *testing.T) {
	d := makeDemo(t)
	// A response was lost: the first operation completed but the phone has to
	// present exactly the same op ID again. Never accept the body as user ID.
	post := d.batch(0, cb(12, "first", "ownerone", 145, 0))
	d.call(t, d.r.Invites["careone"], post, 200)
	got := parse(t, d.call(t, d.r.Invites["careone"], post, 200))
	if got.Cursor != 1 || len(got.Items) != 1 || got.Items[0].By != "careone" || !got.Acks[0].Ok || got.Acks[0].Accepted != 1 {
		t.Fatal("retry or author")
	}
	d.call(t, d.r.Invites["caretwo"], post, 409)
	goNow := make(chan struct{})
	var wg sync.WaitGroup
	results := make([][]byte, 2)
	for i, name := range []string{"caretwo", "careone"} {
		wg.Add(1)
		go func(i int, name string) {
			defer wg.Done()
			<-goNow
			status, b, e := d.send(d.r.Invites[name], d.batch(1, cb(20+i, "first", name, 151+i, 1)))
			if e != nil || status != 200 {
				t.Error("concurrent edit failed")
				return
			}
			results[i] = b
		}(i, name)
	}
	close(goNow)
	wg.Wait()
	a, b := parse(t, results[0]), parse(t, results[1])
	if len(a.Acks) != 1 || len(b.Acks) != 1 || a.Acks[0].Ok == b.Acks[0].Ok || a.Acks[0].Entry != b.Acks[0].Entry || a.Cursor != 2 || b.Cursor != 2 {
		t.Fatal("conflicting write was not returned for review")
	}
	for _, name := range roles {
		state := parse(t, d.call(t, d.r.Invites[name], hello, 200))
		if state.Cursor != 2 || len(state.Items) != 1 || state.Items[0].Amount != a.Acks[0].Entry.Amount {
			t.Fatal("different snapshots")
		}
	}
	// A delayed retry from the first operation must not undo the later edit.
	back := parse(t, d.call(t, d.r.Invites["careone"], post, 200))
	if back.Cursor != 2 || back.Acks[0].Accepted != 1 || back.Acks[0].Entry.Rev != 2 {
		t.Fatal("old retry changed winner")
	}
}
func TestPagingAndBoundaries(t *testing.T) {
	d := makeDemo(t)
	for j := 0; j < 5; j++ {
		rows := []string{}
		for i := 0; i < 50; i++ {
			rows = append(rows, cb(100+j*50+i, "note", "caretwo", 0, 0))
		}
		d.call(t, d.r.Invites["caretwo"], d.batch(j*50, rows...), 200)
	}
	first := parse(t, d.call(t, d.r.Invites["viewer"], hello, 200))
	if !first.More || len(first.Items) != 200 || first.Cursor != 200 {
		t.Fatal("first page")
	}
	next := parse(t, d.call(t, d.r.Invites["viewer"], d.batch(200), 200))
	if next.More || len(next.Items) != 50 || next.Cursor != 250 {
		t.Fatal("second page")
	}
	d.call(t, d.r.Invites["viewer"], d.batch(251), 409)
	d.call(t, d.r.Invites["careone"], strings.Replace(d.batch(250), d.r.Family, testID, 1), 409)
	d.call(t, d.r.Invites["careone"], strings.Replace(d.batch(250), `"epoch":""`, `"epoch":"`+testID+`"`, 1), 409)
	for _, name := range []string{"viewer", "ownertwo", "ownerone"} {
		d.call(t, d.r.Invites[name], d.batch(250, cb(900, "note", name, 0, 0)), 403)
	}
	d.call(t, d.r.Invites["caretwo"], d.batch(250, cb(901, "first", "caretwo", 1900, 0)), 400)
	last := parse(t, d.call(t, d.r.Invites["ownertwo"], d.batch(250), 200))
	if last.Cursor != 250 || len(last.Items) != 0 {
		t.Fatal("bad changes altered store")
	}
}
func TestOnlyThisRoute(t *testing.T) {
	d := makeDemo(t)
	for _, path := range []string{"/", "/health", "/v1/sync?abc=1", "/show", "/state", "/notices", "/admin", "/v1/sync/", "/v1/sync/state"} {
		req := httptest.NewRequest("POST", path, strings.NewReader(hello))
		req.Host = stubHost
		w := httptest.NewRecorder()
		d.g.ServeHTTP(w, req)
		if w.Code != 404 || w.Body.Len() != 0 {
			t.Fatal("unexpected route")
		}
	}
	key := d.r.Invites["caretwo"]
	d.call(t, key, strings.Repeat("a", maxInput+1), 413)
	d.call(t, key, "{}", 400)
	d.call(t, key, strings.Replace(hello, `"cursor":0`, `"unknown":"field"`, 1), 400)
	d.call(t, key, strings.Replace(hello, "[]", "null", 1), 400)
	d.call(t, key, hello, 200)
	for _, v := range []struct {
		method, host string
		code         int
	}{{"POST", "other.ts.net", 404}, {"GET", stubHost, 404}, {"POST", stubHost, 401}} {
		req := httptest.NewRequest(v.method, apiPath, nil)
		req.Host = v.host
		w := httptest.NewRecorder()
		d.g.ServeHTTP(w, req)
		if w.Code != v.code {
			t.Fatal("method/host/auth check")
		}
	}
}
func TestRejectOtherConfig(t *testing.T) {
	r := route{Host: stubHost, Port: 24003}
	data := fmt.Sprintf(`{"TCP":{"443":{"HTTPS":true}},"AllowFunnel":{"%s:443":true},"Web":{"%s:443":{"Handlers":{"/v1/sync":{"Proxy":"%s"}}}}}`, r.Host, r.Host, r.target())
	if !ours([]byte(data), r) || !vacant([]byte("null")) || !vacant([]byte("{}")) {
		t.Fatal("dedicated mount")
	}
	for _, pair := range [][2]string{{"24003", "8433"}, {"443", "8443"}, {"true", "false"}, {"TCP", "Foreground"}, {"Handlers", "Services"}, {"/v1/sync", "/"}, {"127.0.0.1", "192.168.1.1"}, {`"TCP"`, `"Other":{},"TCP"`}} {
		raw := []byte(strings.ReplaceAll(data, pair[0], pair[1]))
		if ours(raw, r) || vacant(raw) {
			t.Fatal("mismatch accepted")
		}
	}
}
func TestLocalOnlyPanel(t *testing.T) {
	p := newPanel("127.0.0.1:25041", func() {})
	r := route{Host: stubHost, Invites: map[string]string{"caretwo": secret()}}
	p.info = result{Screen: "live", cfg: &r}
	for _, x := range []struct {
		method, path, origin, ip string
		code                     int
	}{
		{"GET", "state", "", "127.0.0.1", 200}, {"GET", "card/caretwo", "", "127.0.0.1", 404}, {"GET", "state", "", "192.0.2.4", 404},
		{"POST", "card/caretwo", "http://" + p.host, "127.0.0.1", 200}, {"POST", "card/bad", "http://" + p.host, "127.0.0.1", 404},
		{"POST", "rotate/caretwo", "https://any.example", "127.0.0.1", 403}, {"POST", "pause", "", "127.0.0.1", 403},
	} {
		req := httptest.NewRequest(x.method, p.base+x.path, nil)
		req.Host = p.host
		req.RemoteAddr = x.ip + ":12345"
		req.Header.Set("Origin", x.origin)
		req.Header.Set("X-Dami", p.nonce)
		w := httptest.NewRecorder()
		p.ServeHTTP(w, req)
		if w.Code != x.code || strings.Contains(w.Body.String(), r.Invites["caretwo"]) {
			t.Fatal("panel state leak or unexpected status")
		}
		if x.method == "POST" && x.code == 200 && !strings.HasPrefix(w.Body.String(), "\x89PNG") {
			t.Fatal("QR missing")
		}
	}
	if !p.expired(time.Now().Add(13 * time.Minute)) {
		t.Fatal("panel expiration")
	}
}
func TestRotate(t *testing.T) {
	d := makeDemo(t)
	orig := d.r
	f := family{ID: d.r.Family, Tokens: map[string]string{}}
	for k, v := range orig.Keys {
		f.Tokens[k] = v
	}
	f.Tokens["caretwo"] = secret()
	other, e := plan(f, orig.Host, orig.IP, orig.Cert, 23455, &orig)
	if e != nil {
		t.Fatal(e)
	}
	for _, name := range roles {
		if (orig.Invites[name] == other.Invites[name]) != (name != "caretwo") {
			t.Fatal("rotation scope")
		}
	}
	f.Epoch = testID
	restored, e := plan(f, orig.Host, orig.IP, orig.Cert, 23455, &orig)
	if e != nil {
		t.Fatal(e)
	}
	for _, name := range roles {
		if restored.Invites[name] == orig.Invites[name] {
			t.Fatal("restored ticket reused")
		}
	}
	f.ID = testID
	if _, e = plan(f, orig.Host, orig.IP, orig.Cert, 23455, &orig); e == nil {
		t.Fatal("unexpected household")
	}
}
func TestSnapshot(t *testing.T) {
	d := makeDemo(t)
	tmp := t.TempDir()
	home, e := filepath.Abs("../..")
	if e != nil {
		t.Fatal(e)
	}
	_ = d
	script := `import {family,openStore} from './server/app.mjs';import {join} from 'node:path';const f=family(process.argv[1]);const db=openStore(join(process.argv[1],'dami.sqlite'));console.log(f.id);db.close()`
	create := exec.Command("node", "--no-warnings", "--input-type=module", "-e", script, tmp)
	create.Dir = home
	b, e := create.Output()
	if e != nil {
		t.Fatal(e)
	}
	id := strings.TrimSpace(string(b))
	pass := secret()
	info, _ := json.Marshal(map[string]string{"id": id, "phrase": pass})
	run := exec.Command("node", "--no-warnings", "snapshot.mjs", home, tmp, tmp)
	run.Stdin = bytes.NewReader(info)
	body, e := run.Output()
	if e != nil || !json.Valid(body) || bytes.Contains(body, []byte(id)) || bytes.Contains(body, []byte(pass)) {
		t.Fatal("encrypted snapshot check")
	}
	if _, e = os.Stat(filepath.Join(tmp, "dami.sqlite")); e != nil {
		t.Fatal(e)
	}
}
func TestHealth(t *testing.T) {
	d := makeDemo(t)
	if !d.g.health(context.Background()) {
		t.Fatal("role checks")
	}
	d.call(t, d.r.Probe, "", 204)
	if parse(t, d.call(t, d.r.Invites["viewer"], hello, 200)).Cursor != 0 {
		t.Fatal("check wrote a row")
	}
}
