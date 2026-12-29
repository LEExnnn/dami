package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

type standIn func(*http.Request) (*http.Response, error)

func (s standIn) RoundTrip(r *http.Request) (*http.Response, error) { return s(r) }
func pretendKey() (string, error)                                   { return "sk-" + strings.Repeat("T", 30), nil }
func pretendAnswer(code int, body string) *http.Response {
	return &http.Response{StatusCode: code, Body: io.NopCloser(strings.NewReader(body)), Header: http.Header{}}
}
func envelope(raw string) *http.Response {
	// The private trace must never reach the caller even if a provider returns one.
	b, _ := json.Marshal(raw)
	return pretendAnswer(200, fmt.Sprintf(`{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":%s,"reasoning_content":"NOT-FOR-DISPLAY"}}]}`, b))
}

const exampleAnswer = `{"kind":"daily","answer":"试试面对面玩躲猫猫。","steps":["等宝宝清醒、有兴致时，坐在他面前。","用手遮住自己的脸，再笑着露出来。","宝宝扭头或累了，就停下来休息。"]}`
const exampleRequest = `{"action":"ask","months":8,"question":"在家陪宝宝玩什么？"}`

func fakeDeepSeek(t *testing.T) standIn {
	t.Helper()
	return func(req *http.Request) (*http.Response, error) {
		k, _ := pretendKey()
		if req.URL.String() != coachURL || req.Method != "POST" || req.Header.Get("Authorization") != "Bearer "+k ||
			len(req.Header) != 2 || req.Header.Get("Content-Type") != "application/json" || req.GetBody != nil {
			t.Error("unintended outbound metadata")
		}
		b, e := io.ReadAll(req.Body)
		_ = req.Body.Close()
		var m modelBody
		if e != nil || decodeStrict(b, &m) != nil || m.Model != "deepseek-flash" || m.Thinking["type"] != "disabled" || m.Format["type"] != "json_object" || m.Stream || m.MaxTokens != 480 ||
			len(m.Messages) != 2 || m.Messages[0].Role != "system" || m.Messages[0].Content != coachPrompt || m.Messages[1].Role != "user" {
			t.Error("unexpected model input")
			return pretendAnswer(400, ""), nil
		}
		var in struct {
			Months   int    `json:"months"`
			Question string `json:"question"`
		}
		if decodeStrict([]byte(m.Messages[1].Content), &in) != nil || in.Months < 0 || in.Months > 216 ||
			(in.Question != "在家陪宝宝玩什么？" && in.Question != "在家怎样跟宝宝玩躲猫猫？" && in.Question != "辅食做多软合适？") {
			t.Error("only completed months and the selected synthetic question should leave the gateway")
			return pretendAnswer(400, ""), nil
		}
		if in.Question == "辅食做多软合适？" {
			return envelope(`{"kind":"clarify","answer":"宝宝现在能吃哪种质地的食物？","steps":[]}`), nil
		}
		return envelope(exampleAnswer), nil
	}
}

func askGateway(g *gateway, k, body string) (int, coachReply, string) {
	req := httptest.NewRequest("POST", apiPath, strings.NewReader(body))
	req.Host = stubHost
	req.Header.Set("Authorization", "Bearer "+k)
	req.Header.Set("Content-Type", coachMedia)
	req.Header.Set("X-Forwarded-For", "192.0.2.44")
	w := httptest.NewRecorder()
	g.ServeHTTP(w, req)
	var v coachReply
	if w.Code == 200 && (w.Header().Get("Content-Type") != coachMedia || json.Unmarshal(w.Body.Bytes(), &v) != nil) {
		return 0, v, ""
	}
	return w.Code, v, w.Body.String()
}
func TestAdvisorIsolatedPayloadAndRoles(t *testing.T) {
	d := makeDemo(t)
	first := d.r.Invites["careone"]
	check := func(key, body string, code int, expect string) {
		t.Helper()
		actual, v, raw := askGateway(d.g, key, body)
		if actual != code || v.Kind != expect {
			t.Fatalf("got %d %q want %d %q", actual, v.Kind, code, expect)
		}
		for _, s := range []string{"NOT-FOR-DISPLAY", d.r.Family, key, "sk-"} {
			if strings.Contains(raw, s) {
				t.Fatal("private data exposed")
			}
		}
	}
	const probe = `{"action":"status"}`
	check(first, probe, 200, "off")
	d.g.coach = makeCoach(func() (string, error) { return "", errors.New("unavailable") }, nil)
	check(first, exampleRequest, 200, "off")
	var count atomic.Int32
	fake := fakeDeepSeek(t)
	d.g.coach = makeCoach(pretendKey, standIn(func(req *http.Request) (*http.Response, error) {
		count.Add(1)
		return fake(req)
	}))
	check(secret(), probe, 401, "")
	check(d.r.Probe, exampleRequest, 403, "")
	check(first, probe, 200, "ready")
	check(first, `{"action":"status","months":7}`, 400, "")
	check(first, `{"action":"ask","question":"test"}`, 400, "")
	check(first, `{"action":"ask","months":-1,"question":"test"}`, 400, "")
	check(first, `{"action":"ask","months":9,"question":"test","note":"never"}`, 400, "")
	check(first, `{"action":"ask","months":8,"question":"test"}{}`, 400, "")
	check(first, strings.Repeat("b", maxCoachBody+1), 413, "")
	for q, k := range map[string]string{"叫 不 醒": "urgent", "嘴唇紫了": "urgent", "误吞纽扣电池": "urgent", "宝宝噎住了": "urgent", "发烧了怎么办": "doctor", "D3加量？": "doctor", "布洛芬多少": "doctor", "家庭码 DM1|abc": "private", "电话１３８００００００００": "private"} {
		check(first, strings.Replace(exampleRequest, "在家陪宝宝玩什么？", q, 1), 200, k)
	}
	if count.Load() != 0 {
		t.Fatal("non-billable calls reached provider")
	}
	for _, name := range roles {
		check(d.r.Invites[name], exampleRequest, 200, "daily")
	}
	if count.Load() != int32(len(roles)) {
		t.Fatal("one call per explicit ask")
	}
	if msg := testCoachWith(context.Background(), mustPretendKey(), fake); msg != "" {
		t.Fatal(msg)
	}
	d.call(t, first, d.batch(0), 200)
}

func mustPretendKey() string { k, _ := pretendKey(); return k }

func TestAdvisorResponsesFailClosed(t *testing.T) {
	for _, x := range []struct {
		code      int
		raw, kind string
	}{
		{401, "private", "key"}, {402, "private", "credit"}, {403, "private", "key"}, {429, "private", "busy"},
		{500, "private", "unavailable"}, {302, "private", "unavailable"}, {200, "", "unavailable"},
		{200, strings.Repeat("a", maxCoachOutput+1), "unavailable"},
		{200, `{"choices":[{"finish_reason":"length","message":{"role":"assistant","content":"{}"}}]}`, "unavailable"},
	} {
		out := queryDeepSeek(context.Background(), standIn(func(req *http.Request) (*http.Response, error) {
			r := pretendAnswer(x.code, x.raw)
			r.Header.Set("Location", "https://example.invalid")
			return r, nil
		}), mustPretendKey(), 7, "测试")
		if out.Kind != x.kind || out.Answer != "" || len(out.Steps) > 0 {
			t.Fatalf("unexpected reply for %d", x.code)
		}
	}
	for raw, want := range map[string]string{
		exampleAnswer: "daily",
		`{"kind":"clarify","answer":"现在能自己坐稳吗？","steps":[]}`:                  "clarify",
		`{"kind":"doctor","answer":"unsafe"}`:                                 "doctor",
		`{"kind":"urgent","answer":"unsafe"}`:                                 "urgent",
		`{"kind":"other","answer":"unsafe"}`:                                  "other",
		`{"kind":"daily","answer":"需要吃布洛芬","steps":["给药"]}`:                   "doctor",
		`{"kind":"daily","answer":"可以趴着睡","steps":["试试看"]}`:                   "doctor",
		`{"kind":"daily","answer":"呼吸困难也没问题","steps":["等一下"]}`:                "urgent",
		`{"kind":"daily","answer":"ok","steps":[]}`:                           "unavailable",
		`{"kind":"daily","answer":"ok","steps":["1","2","3","4"]}`:            "unavailable",
		`{"kind":"daily","answer":"ok","steps":["help"],"note":"unexpected"}`: "unavailable",
		`{"kind":"clarify","answer":"<script>x"}`:                             "unavailable",
		`{"kind":"ready"}`: "unavailable",
		"invalid":          "unavailable",
	} {
		v := cleanReply(raw)
		if v.Kind != want || (want != "daily" && want != "clarify" && (v.Answer != "" || len(v.Steps) > 0)) {
			t.Fatalf("unsafe or incorrect model response: expected %s got %s", want, v.Kind)
		}
	}
}

func TestAdvisorCannotBlockSync(t *testing.T) {
	started := make(chan bool, 2)
	release := make(chan struct{})
	answer := make(chan string, 2)
	fake := makeCoach(pretendKey, standIn(func(r *http.Request) (*http.Response, error) {
		started <- true
		select {
		case <-release:
			return envelope(exampleAnswer), nil
		case <-r.Context().Done():
			return nil, r.Context().Err()
		}
	}))
	d := newDemo(t, fake)
	for _, role := range []string{"caretwo", "viewer"} {
		go func(k string) {
			_, v, _ := askGateway(d.g, k, exampleRequest)
			answer <- v.Kind
		}(d.r.Invites[role])
	}
	for i := 0; i < 2; i++ {
		select {
		case <-started:
		case <-time.After(2 * time.Second):
			close(release)
			t.Fatal("provider not started")
		}
	}
	_, v, _ := askGateway(d.g, d.r.Invites["ownerone"], exampleRequest)
	if v.Kind != "busy" {
		close(release)
		t.Fatal("no back pressure")
	}
	// Hold the two paid calls while exercising the actual relay to the synthetic Node service.
	d.call(t, d.r.Invites["careone"], d.batch(0, cb(1, "first", "careone", 100, 0)), 200)
	d.call(t, d.r.Invites["viewer"], d.batch(0), 200)
	close(release)
	for i := 0; i < 2; i++ {
		if <-answer != "daily" {
			t.Fatal("lost answer")
		}
	}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	v = queryDeepSeek(ctx, standIn(func(r *http.Request) (*http.Response, error) {
		if r.Context().Err() == nil {
			t.Fatal("missing caller cancellation")
		}
		return nil, r.Context().Err()
	}), mustPretendKey(), 8, "测试")
	if v.Kind != "unavailable" {
		t.Fatal("client cancellation escaped")
	}
}

func TestAdvisorBudget(t *testing.T) {
	a := makeCoach(pretendKey, nil)
	now := time.Date(2027, 1, 1, 14, 0, 0, 0, time.UTC)
	for i := 0; i < 24; i++ {
		if !a.allow("caretwo", false, now) {
			t.Fatal("ping limit")
		}
	}
	if a.allow("caretwo", false, now) || a.sent != 0 {
		t.Fatal("probe charged")
	}
	for i := 0; i < maxCoachDay; i++ {
		tm := now.Add(time.Duration(i/5) * time.Minute)
		if !a.allow("caretwo", true, tm) || i%5 == 4 && a.allow("caretwo", true, tm) {
			t.Fatal("minute cap")
		}
	}
	if a.allow("viewer", true, now.Add(time.Hour)) || !a.allow("viewer", true, now.Add(2*time.Hour)) {
		t.Fatal("Beijing day cap")
	}
}

func TestAdvisorLocalAdmin(t *testing.T) {
	p := newPanel("127.0.0.1:24700", func() {})
	cfg := route{Family: secret(), Probe: secret()}
	p.info = result{Screen: "live", Coach: "off", cfg: &cfg}
	var calls atomic.Int32
	p.configure = func(ctx context.Context, r route, key string) (string, string) {
		if r.Probe != cfg.Probe {
			t.Error("missing binding")
		}
		calls.Add(1)
		if key == "" {
			return "off", "removed"
		}
		if key != mustPretendKey() {
			t.Error("unexpected input")
		}
		return "on", "ok"
	}
	post := func(cmd, body string, expected int) string {
		t.Helper()
		meth := "POST"
		if cmd == "state" {
			meth = "GET"
		}
		req := httptest.NewRequest(meth, p.base+cmd, strings.NewReader(body))
		req.Host = p.host
		req.RemoteAddr = "127.0.0.1:39284"
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Origin", "http://"+p.host)
		req.Header.Set("X-Dami", p.nonce)
		w := httptest.NewRecorder()
		p.ServeHTTP(w, req)
		text := w.Body.String()
		if w.Code != expected || strings.Contains(text, mustPretendKey()) || strings.Contains(text, cfg.Probe) || strings.Contains(text, cfg.Family) {
			t.Fatalf("unexpected result on %s (%d)", cmd, w.Code)
		}
		return text
	}
	wait := func(state string) {
		for i := 0; i < 100; i++ {
			if strings.Contains(post("state", "", 200), `"Coach":"`+state+`"`) {
				return
			}
			time.Sleep(2 * time.Millisecond)
		}
		t.Fatal("panel state")
	}
	ok := `{"key":"` + mustPretendKey() + `"}`
	post("coach-enable", "", 400)
	post("coach-enable", `{"key":"bad"}`, 400)
	post("coach-enable", strings.Repeat(" ", 513), 400)
	post("coach-clear", ok, 403)
	post("restart", ok, 403)
	post("coach-update", "", 409)
	post("coach-enable", ok, 202)
	wait("on")
	post("coach-clear", "", 202)
	wait("off")
	if calls.Load() != 2 {
		t.Fatal("stale or duplicate panel operation")
	}
	d := makeDemo(t)
	before := d.r
	after, err := plan(family{ID: before.Family, Epoch: before.Epoch, Tokens: before.Keys}, before.Host, before.IP, before.Cert, before.Port, &before)
	if err != nil || !sameInvites(before, after) {
		t.Fatal("compatible update should preserve invites")
	}
	after.Invites["ownerone"] = secret()
	if sameInvites(before, after) {
		t.Fatal("update did not detect a changed invite")
	}
}
