package main

import (
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	qr "github.com/skip2/go-qrcode"
)

//go:embed console.html
var document string

//go:embed notices.txt
var notices string

type result struct {
	Screen, Title, Text, Machine, Expiry, Backup string
	Coach, CoachNote                             string
	Boot, Restarted, TLS, Original, Traffic      bool
	cfg                                          *route
}
type panel struct {
	mu                sync.Mutex
	info              result
	host, base, nonce string
	perform           func(context.Context, string, string, func(string)) (result, error)
	configure         func(context.Context, route, string) (string, string)
	stop              func()
	active            time.Time
}

func newPanel(addr string, stop func()) *panel {
	return &panel{host: addr, base: "/" + secret() + "/", nonce: secret(), stop: stop, active: time.Now(), info: result{Screen: "busy", Title: "正在核对家庭服务"}}
}
func (p *panel) progress(msg string) {
	p.mu.Lock()
	p.info.Title = msg
	p.mu.Unlock()
	fmt.Println(msg)
}
func safeMessage(e error) string {
	if os.IsPermission(e) {
		return "Windows 拒绝了访问，请确认使用原来的管理员账户。"
	}
	var pathErr *os.PathError
	if errors.As(e, &pathErr) {
		return "文件检查失败，请保留已安装的原版文件，再确认权限和磁盘空间。"
	}
	if len(e.Error()) > 260 {
		return "检查未完成。请核对 Windows 权限和网络。"
	}
	return e.Error()
}
func (p *panel) work(action, role string) {
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Minute)
	defer cancel()
	result, e := p.perform(ctx, action, role, p.progress)
	if e != nil {
		result.Screen = "error"
		result.Title = "这一步没有完成"
		result.Text = safeMessage(e)
		result.cfg = nil
		fmt.Println(result.Title, result.Text)
	} else {
		fmt.Println(result.Title)
		if result.Screen == "live" {
			fmt.Println("原家庭与外出服务已通过连接检查。")
			if result.Boot {
				fmt.Println("已核对自动启动和服务故障恢复。")
			}
			if result.Restarted {
				fmt.Println("外出服务独立重启通过。")
			}
			if result.TLS {
				fmt.Println("HTTPS 回连检查通过。")
			}
		}
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.info = result
	p.active = time.Now()
}
func (p *panel) expired(now time.Time) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.info.Screen != "busy" && now.Sub(p.active) > 12*time.Minute
}
func (p *panel) changeCoach(old result, key string) {
	ctx, cancel := context.WithTimeout(context.Background(), 32*time.Second)
	defer cancel()
	state, note := p.configure(ctx, *old.cfg, key)
	if state != "" {
		old.Coach = state
	}
	old.CoachNote = note
	p.mu.Lock()
	defer p.mu.Unlock()
	p.info = old
	p.active = time.Now()
}
func (p *panel) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	protect(w)
	ip, _, e := net.SplitHostPort(r.RemoteAddr)
	if e != nil || ip != "127.0.0.1" || r.Host != p.host || r.URL.IsAbs() || !strings.HasPrefix(r.RequestURI, p.base) ||
		r.Header.Get("Forwarded") != "" || r.Header.Get("X-Forwarded-For") != "" || p.expired(time.Now()) {
		reject(w, 404)
		return
	}
	cmd := strings.TrimPrefix(r.RequestURI, p.base)
	var input struct {
		Key string `json:"key"`
	}
	if r.Method == "POST" {
		if r.Header.Get("Origin") != "http://"+p.host || r.Header.Get("X-Dami") != p.nonce || (r.ContentLength != 0 && cmd != "coach-enable") {
			reject(w, 403)
			return
		}
		if cmd == "coach-enable" {
			if r.ContentLength < 1 || r.ContentLength > 512 || len(r.Header.Values("Content-Type")) != 1 || r.Header.Get("Content-Type") != "application/json" || r.Header.Get("Content-Encoding") != "" {
				reject(w, 400)
				return
			}
			b, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 512))
			defer clear(b)
			if err != nil || decodeStrict(b, &input) != nil || !coachKey.MatchString(input.Key) {
				reject(w, 400)
				return
			}
		}
	} else if r.Method != "GET" {
		reject(w, 405)
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if r.Method == "GET" {
		switch cmd {
		case "":
			w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'nonce-"+p.nonce+"'; style-src 'nonce-"+p.nonce+"'; img-src blob:; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			_, _ = io.WriteString(w, strings.ReplaceAll(document, "__NONCE__", p.nonce))
		case "notices":
			w.Header().Set("Content-Type", "text/plain; charset=utf-8")
			_, _ = io.WriteString(w, notices)
		case "state":
			// Explicitly unexported cfg is never included in JSON.
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			_ = json.NewEncoder(w).Encode(p.info)
		default:
			reject(w, 404)
		}
		return
	}
	screen := p.info.Screen
	if screen == "busy" {
		reject(w, 409)
		return
	}
	verb, role, hasRole := strings.Cut(cmd, "/")
	if hasRole && (labels[role] == "" || !(verb == "rotate" || verb == "card")) {
		reject(w, 404)
		return
	}
	switch verb {
	case "coach-enable", "coach-clear":
		if screen != "live" || p.info.cfg == nil || p.configure == nil || (p.info.Coach != "on" && p.info.Coach != "off" && p.info.Coach != "invalid") {
			reject(w, 409)
			return
		}
		old := p.info
		p.info = result{Screen: "busy", Title: "正在更新问答设置", Text: "打卡和提醒仍可使用。请保持窗口打开。"}
		p.active = time.Now()
		w.WriteHeader(202)
		go p.changeCoach(old, input.Key)
		return
	case "coach-update":
		if screen != "live" || p.info.cfg == nil || p.info.Coach != "upgrade" {
			reject(w, 409)
			return
		}
	case "card":
		if !hasRole || screen != "live" || p.info.cfg == nil {
			reject(w, 409)
			return
		}
		val := p.info.cfg.code(role)
		if val == "" {
			reject(w, 409)
			return
		}
		png, e := qr.Encode(val, qr.Medium, -10)
		if e != nil {
			reject(w, 500)
			return
		}
		p.active = time.Now()
		w.Header().Set("Content-Type", "image/png")
		_, _ = w.Write(png)
		return
	case "close":
		w.WriteHeader(204)
		p.stop()
		return
	case "pause", "rotate", "restart":
		if (screen != "live" && !(screen == "error" && verb == "pause")) || (verb == "rotate" && !hasRole) {
			reject(w, 409)
			return
		}
	case "install":
		if screen != "ready" && screen != "paused" {
			reject(w, 409)
			return
		}
	case "inspect":
	default:
		reject(w, 404)
		return
	}
	p.info = result{Screen: "busy", Title: "正在检查 Windows 服务"}
	p.active = time.Now()
	w.WriteHeader(202)
	go p.work(verb, role)
}
