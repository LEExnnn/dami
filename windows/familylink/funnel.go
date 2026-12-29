package main

import (
	"context"
	"encoding/json"
	"errors"
	"net/netip"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

// Refuse to take over another operator's Serve/Funnel rules. Only manage
// the single dedicated HTTPS mount, never use a blanket reset.
type machine struct{ Host, IP, Expiry string }

func identity(b []byte) (machine, error) {
	var st struct {
		BackendState string
		Self         struct {
			Online, Expired    bool
			DNSName, KeyExpiry string
			TailscaleIPs       []string
		}
		TailscaleIPs []string
	}
	if json.Unmarshal(b, &st) != nil || st.BackendState != "Running" || !st.Self.Online || st.Self.Expired {
		return machine{}, errors.New("这台电脑的 Tailscale 尚未连接，请核对登录及网络。")
	}
	host := strings.ToLower(strings.TrimSuffix(st.Self.DNSName, "."))
	if !nodeDNS.MatchString(host) {
		return machine{}, errors.New("没有读到本机的 Tailscale 域名，请核对 MagicDNS。")
	}
	expiry := ""
	if when, e := time.Parse(time.RFC3339, st.Self.KeyExpiry); e == nil && !when.IsZero() {
		expiry = when.Local().Format("2006-01-02")
	}
	for _, raw := range append(st.Self.TailscaleIPs, st.TailscaleIPs...) {
		ip, e := netip.ParseAddr(raw)
		if e == nil && ip.Is4() && tailRange.Contains(ip) {
			return machine{host, ip.String(), expiry}, nil
		}
	}
	return machine{}, errors.New("没有读到电脑的 Tailscale IPv4 地址。")
}
func vacant(b []byte) bool {
	var v map[string]json.RawMessage
	return json.Unmarshal(b, &v) == nil && len(v) == 0
}
func ours(b []byte, r route) bool {
	var c struct {
		TCP         map[string]struct{ HTTPS bool }
		AllowFunnel map[string]bool
		Web         map[string]struct {
			Handlers map[string]struct{ Proxy string }
		}
	}
	if decodeStrict(b, &c) != nil {
		return false
	}
	key := r.Host + ":443"
	h := c.Web[key].Handlers
	return len(c.TCP) == 1 && c.TCP["443"].HTTPS && len(c.AllowFunnel) == 1 && c.AllowFunnel[key] && len(c.Web) == 1 && len(h) == 1 && h[apiPath].Proxy == r.target()
}

type cli struct{ path string }

func (c cli) call(ctx context.Context, args ...string) ([]byte, error) {
	sub, cancel := context.WithTimeout(ctx, 18*time.Second)
	defer cancel()
	cmd := exec.CommandContext(sub, c.path, args...)
	cmd.Dir = filepath.Dir(c.path)
	executableEnv(cmd)
	b, e := cmd.Output()
	if e != nil {
		return nil, errors.New("Tailscale 命令没有完成，请检查这台电脑的登录和网络。")
	}
	return b, nil
}
func (c cli) machine(ctx context.Context) (machine, error) {
	b, err := c.call(ctx, "status", "--json", "--peers=false")
	if err != nil {
		return machine{}, err
	}
	return identity(b)
}
func (c cli) list(ctx context.Context) ([]byte, error) {
	return c.call(ctx, "serve", "status", "--json")
}

var conflict = errors.New("已经有其他 Serve 或 Funnel 设置，为保留现有服务，本次不修改。")

func (c cli) acceptable(ctx context.Context, old *route) (bool, error) {
	b, e := c.list(ctx)
	if e != nil {
		return false, e
	}
	if vacant(b) {
		return false, nil
	}
	if old != nil && ours(b, *old) {
		return true, nil
	}
	return false, conflict
}
func (c cli) unattended(ctx context.Context) error {
	_, err := c.call(ctx, "set", "--unattended=true")
	if err != nil {
		return errors.New("未能设置电脑无人值守，请使用首次登录 Tailscale 的管理员账户。")
	}
	return nil
}
func (c cli) enable(ctx context.Context, r route) error {
	active, e := c.acceptable(ctx, &r)
	if e != nil || active {
		return e
	}
	_, startErr := c.call(ctx, "funnel", "--bg", "--https=443", "--set-path="+apiPath, r.target())
	// A permission URL or a concurrent configuration change may look successful.
	// Confirm the recorded mount, host, listener, scope and persistent state.
	b, e := c.list(ctx)
	if e == nil && ours(b, r) {
		return nil
	}
	if startErr != nil {
		return startErr
	}
	return errors.New("Tailscale 没有确认专用共享路径，请核对 Funnel 授权和网络。")
}
func (c cli) disable(ctx context.Context, r route) error {
	b, e := c.list(ctx)
	if e != nil {
		return e
	}
	if vacant(b) {
		return nil
	}
	if !ours(b, r) {
		return conflict
	}
	if _, e = c.call(ctx, "funnel", "--https=443", "--set-path="+apiPath, "off"); e != nil {
		return e
	}
	b, e = c.list(ctx)
	if e != nil || !vacant(b) {
		return errors.New("未能确认关闭，请检查共享状态。")
	}
	return nil
}
