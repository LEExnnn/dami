package main

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// Simulate the PC starting its internet-facing worker ahead of its database.
// Failure must leave no successful acknowledgement, and the same request
// should be able to catch up once SproutSampleSync is ready, without a new QR.
func TestOriginalServiceReconnect(t *testing.T) {
	d := makeDemo(t)
	tr := d.g.client.Transport.(*http.Transport)
	dial := tr.DialContext
	var offline atomic.Bool
	tr.DialContext = func(ctx context.Context, n, a string) (net.Conn, error) {
		if offline.Load() {
			return nil, errors.New("simulated downtime")
		}
		return dial(ctx, n, a)
	}
	key := d.r.Invites["caretwo"]
	write := d.batch(0, cb(102, "note", "caretwo", 0, 0))
	offline.Store(true)
	d.call(t, key, write, 503)
	d.call(t, d.r.Probe, "", 503)
	offline.Store(false)
	if parse(t, d.call(t, key, hello, 200)).Cursor != 0 {
		t.Fatal("unacknowledged write")
	}
	d.call(t, d.r.Probe, "", 204)
	d.call(t, key, write, 200)
	tr.CloseIdleConnections()
	offline.Store(true)
	d.call(t, key, write, 503)
	offline.Store(false)
	again := parse(t, d.call(t, key, write, 200))
	if again.Cursor != 1 || len(again.Items) != 1 || len(again.Acks) != 1 || !again.Acks[0].Ok {
		t.Fatal("recovery should commit once")
	}
	for _, role := range roles {
		other := parse(t, d.call(t, d.r.Invites[role], hello, 200))
		if other.Cursor != 1 || len(other.Items) != 1 || other.Items[0].By != "caretwo" {
			t.Fatal("role out of sync after recovery")
		}
	}
}

func TestParentPlanAppointmentAndWithdrawal(t *testing.T) {
	d := makeDemo(t)
	edit := func(op int, kind, who string, rev int, remove bool) string {
		var obj map[string]any
		if err := json.Unmarshal([]byte(cb(op, kind, who, 0, rev)), &obj); err != nil {
			t.Fatal(err)
		}
		switch kind {
		case "plan":
			obj["id"], obj["day"], obj["detail"], obj["note"], obj["minute"] = "family-plan", "2000-01-01", "510,240,45,20,1230,15", "foods1|ri,be|", 0
		case "visit":
			obj["id"], obj["state"], obj["note"] = testID, "planned", "预约复查（仅测试）"
		}
		obj["deleted"] = remove
		raw, err := json.Marshal(obj)
		if err != nil {
			t.Fatal(err)
		}
		return string(raw)
	}
	change := func(role string, n int, row string) {
		ans := parse(t, d.call(t, d.r.Invites[role], d.batch(n, row), 200))
		if ans.Cursor != n+1 || len(ans.Acks) != 1 || !ans.Acks[0].Ok {
			t.Fatal("unexpected reply for", role)
		}
	}
	change("ownertwo", 0, edit(4201, "plan", "ownertwo", 0, false))
	change("ownerone", 1, edit(4202, "visit", "ownerone", 0, false))
	for _, role := range roles {
		got := parse(t, d.call(t, d.r.Invites[role], hello, 200))
		if got.Cursor != 2 || len(got.Items) != 2 || got.Items[0].Kind != "plan" || got.Items[0].By != "ownertwo" || got.Items[1].Kind != "visit" || got.Items[1].By != "ownerone" {
			t.Fatal("missing plan or appointment", role)
		}
	}
	change("ownerone", 2, edit(4203, "visit", "ownerone", 2, true))
	for _, role := range roles {
		var ans struct {
			Items []struct {
				Deleted bool
				Note    string
			}
			Cursor int
		}
		if json.Unmarshal(d.call(t, d.r.Invites[role], d.batch(2), 200), &ans) != nil || len(ans.Items) != 1 || !ans.Items[0].Deleted || ans.Items[0].Note != "" || ans.Cursor != 3 {
			t.Fatal("withdrawal did not clear content")
		}
	}
}

// Model the exact-path HTTP reverse proxy used by the installed release.
// These are local ephemeral TLS endpoints, not a request to the PC or a real relay.
func TestExactPathProxyRoundTrip(t *testing.T) {
	d := makeDemo(t)
	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	inner := webServer(d.g)
	go func() { _ = inner.Serve(ln) }()
	defer inner.Close()
	target, err := url.Parse("http://" + ln.Addr().String() + apiPath)
	if err != nil {
		t.Fatal(err)
	}
	proxy := &httputil.ReverseProxy{Transport: &http.Transport{Proxy: nil, DisableKeepAlives: true}, Rewrite: func(r *httputil.ProxyRequest) {
		exact := r.Out.URL.Path == ""
		r.SetURL(target)
		if exact {
			r.Out.URL.Path = target.Path
			r.Out.URL.RawPath = target.RawPath
		}
		r.Out.Host = r.In.Host
		r.SetXForwarded()
	}}
	mux := http.NewServeMux()
	mux.Handle(apiPath, http.StripPrefix(apiPath, proxy))
	outside := httptest.NewUnstartedServer(mux)
	outside.EnableHTTP2 = true
	outside.StartTLS()
	defer outside.Close()
	c := outside.Client()
	c.Timeout = 5 * time.Second
	do := func(role, payload string, want int) []byte {
		req, err := http.NewRequest("POST", outside.URL+apiPath, strings.NewReader(payload))
		if err != nil {
			t.Fatal(err)
		}
		req.Host = d.r.Host
		req.Header.Set("Content-Type", "application/json; charset=UTF-8")
		req.Header.Set("Authorization", "Bearer "+role)
		resp, err := c.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		if resp.StatusCode != want || resp.ProtoMajor != 2 {
			t.Fatal("proxy", resp.StatusCode, resp.Proto)
		}
		b, err := io.ReadAll(resp.Body)
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	do(d.r.Probe, "", 204)
	do(d.r.Invites["careone"], d.batch(0, cb(5021, "first", "careone", 155, 0)), 200)
	data := parse(t, do(d.r.Invites["caretwo"], hello, 200))
	if data.Cursor != 1 || len(data.Items) != 1 || data.Items[0].Amount != 155 {
		t.Fatal("proxy did not preserve sync")
	}
}
