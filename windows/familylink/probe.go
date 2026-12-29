package main

import (
	"context"
	"crypto/tls"
	"errors"
	"net"
	"net/http"
	"time"
)

// The native manager never downloads a household's item list for diagnostics.
// A deliberately non-family value can only return 409 after authentication;
// it never enters the SQLite transaction. Use all five roles, including reader.
func (g *gateway) health(ctx context.Context) bool {
	for _, role := range roles {
		_, status := g.relay(ctx, []byte(`{"family":"connection-test-only","epoch":"","cursor":0,"changes":[]}`), role)
		if status != 409 {
			return false
		}
	}
	return true
}
func checkPulse(ctx context.Context, r route, public bool) bool {
	target := "http://" + r.addr()
	timeout := 8 * time.Second
	tr := &http.Transport{Proxy: nil, DisableCompression: true, DisableKeepAlives: false, MaxResponseHeaderBytes: 8192,
		TLSClientConfig: &tls.Config{MinVersion: tls.VersionTLS12}, TLSHandshakeTimeout: 5 * time.Second}
	if public {
		// No family data, private token or QR is sent in this TLS check. Dial this
		// node only and authenticate the HTTPS certificate against its real DNS name.
		target = r.url()
		tr.DialContext = func(ctx context.Context, network, addr string) (net.Conn, error) {
			return (&net.Dialer{Timeout: 2500 * time.Millisecond}).DialContext(ctx, "tcp4", net.JoinHostPort(r.IP, "443"))
		}
	}
	client := &http.Client{Transport: tr, Timeout: timeout, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	defer client.CloseIdleConnections()
	req, e := http.NewRequestWithContext(ctx, http.MethodPost, target+apiPath, nil)
	if e != nil {
		return false
	}
	req.Host = r.Host
	req.Header.Set("Authorization", "Bearer "+r.Probe)
	resp, e := client.Do(req)
	if e != nil {
		return false
	}
	defer resp.Body.Close()
	return resp.StatusCode == http.StatusNoContent
}
func checkHome(ctx context.Context, r route) error {
	g, e := newGateway(r)
	if e != nil {
		return e
	}
	defer g.close()
	if !g.health(ctx) {
		return errors.New("家里原服务的地址、证书或身份校验没有通过，请用 07 核对。")
	}
	return nil
}
