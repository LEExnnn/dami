package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

const stubHost = "fixture.temporary-test.ts.net"

type demo struct {
	g      *gateway
	r      route
	ip     string
	server *httptest.Server
}

func makeDemo(t *testing.T) *demo {
	return newDemo(t, nil)
}
func newDemo(t *testing.T, a *coach) *demo {
	t.Helper()
	cmd := exec.Command("node", "--no-warnings", "fixture.mjs")
	cmd.Env = append(os.Environ(), "LINK_TEST_PIPE=disposable")
	cmd.Stderr = os.Stderr
	in, e := cmd.StdinPipe()
	if e != nil {
		t.Fatal(e)
	}
	out, e := cmd.StdoutPipe()
	if e != nil {
		t.Fatal(e)
	}
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		_ = in.Close()
		if err := cmd.Wait(); err != nil {
			t.Error(err)
		}
	})
	var f struct {
		Identity family
		Cert     string
		Port     int
	}
	row, err := bufio.NewReader(out).ReadBytes('\n')
	if err != nil || json.Unmarshal(row, &f) != nil || f.Port < 1 || f.Port > 65535 {
		t.Fatal("temporary family failed")
	}
	r, e := plan(f.Identity, stubHost, "100.80.80.8", f.Cert, 23455, nil)
	if e != nil {
		t.Fatal(e)
	}
	g, e := newGateway(r)
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(g.close)
	g.coach = a
	addr := fmt.Sprintf("127.0.0.1:%d", f.Port)
	g.client.Transport.(*http.Transport).DialContext = func(ctx context.Context, network, address string) (net.Conn, error) {
		if address != "100.80.80.8:8433" {
			return nil, fmt.Errorf("only the demo can be contacted")
		}
		return (&net.Dialer{Timeout: 3 * time.Second}).DialContext(ctx, "tcp4", addr)
	}
	// Ephemeral TLS for the outside-facing test hop. The internet is never used.
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		req.Host = stubHost
		g.ServeHTTP(w, req)
	}))
	server.EnableHTTP2 = false
	server.Config.SetKeepAlivesEnabled(false)
	server.StartTLS()
	t.Cleanup(server.Close)
	return &demo{g, r, addr, server}
}
func (d *demo) send(k, b string) (int, []byte, error) {
	q, e := http.NewRequest("POST", d.server.URL+apiPath, strings.NewReader(b))
	if e != nil {
		return 0, nil, e
	}
	q.Header.Set("Authorization", "Bearer "+k)
	q.Header.Set("Content-Type", "application/json")
	res, e := d.server.Client().Do(q)
	if e != nil {
		return 0, nil, e
	}
	defer res.Body.Close()
	raw, e := io.ReadAll(res.Body)
	return res.StatusCode, raw, e
}
func (d *demo) call(t *testing.T, k, b string, want int) []byte {
	t.Helper()
	code, raw, err := d.send(k, b)
	if err != nil || code != want {
		t.Fatalf("got %d, expected %d. error %v", code, want, err)
	}
	if want != 200 && len(raw) != 0 {
		t.Fatal("error response exposed data")
	}
	if bytes.Contains(raw, []byte(k)) {
		t.Fatal("echoed token")
	}
	return raw
}
func TestTwoAndroidDevices(t *testing.T) {
	dir := os.Getenv("DAMI_DISPOSABLE_LINK")
	if dir == "" {
		t.Skip("run the two-phone script")
	}
	if !filepath.IsAbs(dir) || !strings.HasPrefix(filepath.Base(dir), "dami-phones-") {
		t.Fatal("need disposable directory")
	}
	d := newDemo(t, makeCoach(pretendKey, fakeDeepSeek(t)))
	write := func(k string, b []byte) {
		if e := os.WriteFile(filepath.Join(dir, k), b, 0600); e != nil {
			t.Fatal(e)
		}
	}
	write("local.crt", pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: d.server.Certificate().Raw}))
	for _, role := range roles {
		local := strings.Replace(d.r.code(role), nodeURL+stubHost, nodeURL+"127.0.0.1:18442", 1)
		png, err := qrcode.Encode(local, qrcode.Medium, -9)
		if err != nil {
			t.Fatal(err)
		}
		write(role+".png", png)
	}
	write("port", []byte(strconv.Itoa(d.server.Listener.Addr().(*net.TCPAddr).Port)))
	for i := 0; i < 3600; i++ {
		if _, err := os.Stat(filepath.Join(dir, "finished")); err == nil {
			body := d.call(t, d.r.Invites["viewer"], hello, 200)
			var got struct {
				Cursor int
				Items  []struct {
					By, Kind string
					Rev      int
				}
			}
			if json.Unmarshal(body, &got) != nil || got.Cursor != 6 || len(got.Items) != 6 {
				t.Fatal("expected exactly six committed changes")
			}
			seen := map[string]string{}
			for _, v := range got.Items {
				seen[v.Kind] = v.By
			}
			if seen["first"] != "careone" || seen["diaper"] != "caretwo" || seen["nap"] != "caretwo" || seen["note"] != "careone" || seen["ready"] != "careone" || seen["wash"] != "caretwo" {
				t.Fatal("role or check-in mismatch")
			}
			t.Log("All 6 items committed once with correct actors.")
			return
		}
		if _, err := os.Stat(filepath.Join(dir, "abort")); err == nil {
			t.Fatal("instrumentation stopped")
		}
		time.Sleep(200 * time.Millisecond)
	}
	t.Fatal("emulator timed out")
}

const hello = `{"cursor":0,"changes":[],"family":"","epoch":""}`

func TestFresh(t *testing.T) {
	d := makeDemo(t)
	for _, r := range roles {
		key := d.r.Invites[r]
		body := d.call(t, key, hello, 200)
		var got struct {
			Role, Family string
			Cursor       int
		}
		if json.Unmarshal(body, &got) != nil || got.Role != r || got.Cursor != 0 || got.Family != d.r.Family {
			t.Fatal("role mismatch")
		}
		d.call(t, d.r.Keys[r], hello, 401)
	}
	d.call(t, secret(), hello, 401)
	d.call(t, d.r.Probe, "", 204)
}
