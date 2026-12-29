package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

const maxInput = 160 * 1024
const maxOutput = 1600000

// All outbound requests go to one fixed, local Tailscale address, via
// system-proxy-free TLS. No incoming path, host, cookie or token is relayed.
type gateway struct {
	coach    *coach
	config   route
	endpoint string
	client   *http.Client
	busy     chan struct{}
	mu       sync.Mutex
	expires  time.Time
	counts   map[string]int
	total    int
}

func newGateway(r route) (*gateway, error) {
	if err := r.validate(); err != nil {
		return nil, err
	}
	leaf, err := r.leaf()
	if err != nil {
		return nil, err
	}
	return transport(r, r.backend(), leaf), nil
}
func transport(r route, endpoint string, leaf *x509.Certificate) *gateway {
	roots := x509.NewCertPool()
	roots.AddCert(leaf)
	pin := sha256.Sum256(leaf.Raw)
	cfg := &tls.Config{MinVersion: tls.VersionTLS12, RootCAs: roots, VerifyConnection: func(s tls.ConnectionState) error {
		if len(s.PeerCertificates) < 1 || sha256.Sum256(s.PeerCertificates[0].Raw) != pin {
			return errors.New("家庭连接证书已变化")
		}
		return nil
	}}
	tr := &http.Transport{Proxy: nil, DisableCompression: true, MaxConnsPerHost: 12, MaxIdleConnsPerHost: 6, IdleConnTimeout: 25 * time.Second, MaxResponseHeaderBytes: 8192,
		TLSClientConfig: cfg, TLSHandshakeTimeout: 2 * time.Second, DialContext: (&net.Dialer{Timeout: 1500 * time.Millisecond}).DialContext}
	client := &http.Client{Transport: tr, Timeout: 6500 * time.Millisecond, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	return &gateway{config: r, client: client, endpoint: endpoint + apiPath, busy: make(chan struct{}, 12)}
}
func (g *gateway) close() { g.client.CloseIdleConnections() }
func (g *gateway) identify(value string) string {
	if !strings.HasPrefix(value, "Bearer ") || len(value) != 50 {
		return ""
	}
	v := []byte(value[7:])
	found := ""
	for _, role := range roles {
		if subtle.ConstantTimeCompare(v, []byte(g.config.Invites[role])) == 1 {
			found = role
		}
	}
	if subtle.ConstantTimeCompare(v, []byte(g.config.Probe)) == 1 {
		found = "check"
	}
	return found
}
func (g *gateway) allow(role string, now time.Time) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	if !g.expires.After(now) {
		g.counts = map[string]int{}
		g.total = 0
		g.expires = now.Add(time.Minute)
	}
	if g.total >= 480 || g.counts[role] >= 180 {
		return false
	}
	g.total++
	g.counts[role]++
	return true
}
func protect(w http.ResponseWriter) {
	h := w.Header()
	h.Set("Cache-Control", "no-store, private")
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
	h.Set("X-Frame-Options", "DENY")
	h.Set("X-Robots-Tag", "noindex, nofollow")
}
func reject(w http.ResponseWriter, status int) {
	w.Header().Set("Connection", "close")
	w.WriteHeader(status)
}

type wireRequest struct {
	Family  *string           `json:"family"`
	Epoch   *string           `json:"epoch"`
	Cursor  *int64            `json:"cursor"`
	Changes []json.RawMessage `json:"changes"`
}

func (g *gateway) validateRequest(b []byte, role string) ([]byte, int) {
	var req wireRequest
	if decodeStrict(b, &req) != nil || req.Family == nil || req.Epoch == nil || req.Cursor == nil || *req.Cursor < 0 || *req.Cursor > 9007199254740991 || req.Changes == nil || len(req.Changes) > 50 {
		return nil, 400
	}
	if *req.Family == "" {
		if *req.Cursor != 0 || *req.Epoch != "" || len(req.Changes) != 0 {
			return nil, 409
		}
	} else if *req.Family != g.config.Family || *req.Epoch != g.config.Epoch {
		return nil, 409
	}
	if role == "viewer" && len(req.Changes) > 0 {
		return nil, 403
	}
	if role == "ownertwo" || role == "ownerone" {
		for _, raw := range req.Changes {
			var e struct {
				Kind string `json:"kind"`
			}
			if json.Unmarshal(raw, &e) != nil || (e.Kind != "plan" && e.Kind != "visit") {
				return nil, 403
			}
		}
	}
	// Normalize just the envelope. The existing server is authoritative for
	// individual fields, permissions, op de-duplication and revision conflicts.
	data, err := json.Marshal(req)
	if err != nil || len(data) > maxInput {
		return nil, 413
	}
	return data, 0
}
func (g *gateway) relay(ctx context.Context, b []byte, role string) ([]byte, int) {
	req, err := http.NewRequestWithContext(ctx, "POST", g.endpoint, bytes.NewReader(b))
	if err != nil {
		return nil, 503
	}
	req.Header.Set("Authorization", "Bearer "+g.config.Keys[role])
	req.Header.Set("Content-Type", "application/json")
	resp, err := g.client.Do(req)
	if err != nil {
		return nil, 503
	}
	defer resp.Body.Close()
	switch resp.StatusCode {
	case 200:
	case 400, 401, 403, 409, 413, 415, 429:
		return nil, resp.StatusCode
	default:
		return nil, 503
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, maxOutput+1))
	if err != nil || len(data) > maxOutput {
		return nil, 503
	}
	var ack struct {
		Family, Epoch, Role string
		Cursor              *int64
		Items, Acks         []json.RawMessage
	}
	if json.Unmarshal(data, &ack) != nil || ack.Family != g.config.Family || ack.Role != role || ack.Epoch != g.config.Epoch ||
		ack.Cursor == nil || ack.Items == nil || ack.Acks == nil {
		return nil, 502
	}
	return data, http.StatusOK
}
func (g *gateway) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	protect(w)
	if r.Method != "POST" || r.RequestURI != apiPath || r.URL.IsAbs() || r.Header.Get("Origin") != "" ||
		(!strings.EqualFold(r.Host, g.config.Host) && !strings.EqualFold(r.Host, g.config.Host+":443")) {
		reject(w, 404)
		return
	}
	if len(r.Header.Values("Authorization")) != 1 {
		reject(w, 401)
		return
	}
	role := g.identify(r.Header.Get("Authorization"))
	if role == "" {
		reject(w, 401)
		return
	}
	if len(r.Header.Values("Content-Type")) == 1 && r.Header.Get("Content-Type") == coachMedia {
		g.coach.serve(w, r, role)
		return
	}
	if !g.allow(role, time.Now()) {
		reject(w, 429)
		return
	}
	if role == "check" {
		if r.ContentLength != 0 {
			reject(w, 400)
			return
		}
		if !g.health(r.Context()) {
			reject(w, 503)
			return
		}
		w.WriteHeader(http.StatusNoContent)
		return
	}
	if len(r.Header.Values("Content-Type")) != 1 || strings.TrimSpace(strings.SplitN(r.Header.Get("Content-Type"), ";", 2)[0]) != "application/json" ||
		r.Header.Get("Content-Encoding") != "" {
		reject(w, 415)
		return
	}
	if r.ContentLength > maxInput {
		reject(w, 413)
		return
	}
	select {
	case g.busy <- struct{}{}:
		defer func() { <-g.busy }()
	default:
		reject(w, 429)
		return
	}
	b, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxInput))
	if err != nil {
		reject(w, 413)
		return
	}
	data, status := g.validateRequest(b, role)
	if status != 0 {
		reject(w, status)
		return
	}
	reply, status := g.relay(r.Context(), data, role)
	if status != 200 {
		reject(w, status)
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_, _ = w.Write(reply)
}
func webServer(h http.Handler) *http.Server {
	return &http.Server{Handler: h, DisableGeneralOptionsHandler: true, ReadHeaderTimeout: 4 * time.Second, ReadTimeout: 8 * time.Second,
		WriteTimeout: 15 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192, ErrorLog: log.New(io.Discard, "", 0)}
}
