package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"golang.org/x/sys/windows/svc"
	"golang.org/x/sys/windows/svc/mgr"
)

func notice(m machine) result {
	return result{Machine: strings.SplitN(m.Host, ".", 2)[0], Expiry: m.Expiry, Original: true}
}
func oldRoute(p paths) (*route, error) {
	if _, e := os.Lstat(p.data); os.IsNotExist(e) {
		return nil, nil
	}
	if trustedDir(p.data) != nil {
		return nil, errors.New("外出配置目录不符合要求。")
	}
	r, e := readRoute(p.file())
	if os.IsNotExist(e) {
		return nil, nil
	}
	return r, e
}
func lastSnapshot(p paths) string {
	rows, _ := os.ReadDir(p.vault())
	for i := len(rows) - 1; i >= 0; i-- {
		row := rows[i]
		if !row.IsDir() || !strings.HasPrefix(row.Name(), "snapshot-") {
			continue
		}
		folder := filepath.Join(p.vault(), row.Name())
		fi, e := os.Lstat(filepath.Join(folder, "before-link.dami"))
		if e == nil && fi.Mode().IsRegular() && fi.Size() > 0 {
			return fi.ModTime().Local().Format("2006-01-02 15:04")
		}
	}
	return ""
}
func tsRunning(m *mgr.Mgr) bool {
	ts, e := m.OpenService("Tailscale")
	if e != nil {
		return false
	}
	defer ts.Close()
	c, e := ts.Config()
	if e != nil || c.StartType != mgr.StartAutomatic {
		return false
	}
	st, e := ts.Query()
	return e == nil && st.State == svc.Running
}
func waitBridge(ctx context.Context, s *mgr.Service, p paths, r route) error {
	end := time.Now().Add(24 * time.Second)
	for ctx.Err() == nil && time.Now().Before(end) {
		if verified(s, p) && checkPulse(ctx, r, false) {
			return nil
		}
		time.Sleep(650 * time.Millisecond)
	}
	return errors.New("没有通过新服务的身份核对，原家庭服务仍保留。")
}
func status(ctx context.Context, m *mgr.Mgr, p paths, s *mgr.Service, r route, node machine, restarted bool) result {
	v := notice(node)
	v.Screen = "live"
	v.Title = "家人可以扫码了"
	v.Text = "新入口、原家庭和五个身份均通过本机检查。手机只需安装「小芽日记」。"
	v.Boot = verified(s, p) && tsRunning(m)
	v.Backup = lastSnapshot(p)
	v.Restarted = restarted
	v.Traffic = true
	v.TLS = checkPulse(ctx, r, true)
	v.cfg = &r
	v.Coach = "upgrade"
	if p.sameProgram(s) {
		v.Coach = p.coachState(r)
	}
	if !v.Boot {
		v.Text = "外出服务已连接，但未核对到 Tailscale 的自动启动，请检查 Windows 服务。"
	}
	if !v.TLS {
		v.Text = "外出服务和五个身份已就绪。本机未能从 HTTPS 入口回连，请用手机流量再确认。"
	}
	return v
}
func manage(ctx context.Context, p paths, action, role string, stage func(string)) (result, error) {
	unlock, e := p.lock()
	if e != nil {
		return result{}, e
	}
	defer unlock()
	m, e := mgr.Connect()
	if e != nil {
		return result{}, e
	}
	defer m.Disconnect()
	s, prev, e := lookup(m, p)
	if e != nil {
		return result{}, e
	}
	defer func() {
		if s != nil {
			s.Close()
		}
	}()
	old, e := oldRoute(p)
	if e != nil {
		return result{}, e
	}
	if action == "pause" {
		if old == nil || s == nil {
			return result{}, errors.New("没有可暂停的外出设置。")
		}
		// Remove only our own mount before giving up the loopback port.
		if e := p.ts.disable(ctx, *old); e != nil {
			return result{}, e
		}
		prev.StartType = mgr.StartManual
		if e := s.UpdateConfig(prev); e != nil {
			return result{}, e
		}
		if e := stop(s); e != nil {
			return result{}, e
		}
		return result{Screen: "paused", Title: "外出入口已暂停", Text: "已核对公网入口关闭。开机不会重新开放，原来的家庭服务没有改动。", Backup: lastSnapshot(p)}, nil
	}
	code, e := original(m, p)
	if e != nil {
		return result{}, e
	}
	node, e := p.ts.machine(ctx)
	if e != nil {
		return result{}, e
	}
	active, e := p.ts.acceptable(ctx, old)
	if e != nil {
		return result{}, e
	}
	if old != nil && node.Host != old.Host {
		return result{}, errors.New("本机 Tailscale 登录或域名已变化。为避免连到别的家庭，已停止。")
	}
	dir, f, cert, e := p.source(node)
	if e != nil {
		return result{}, e
	}
	port := 0
	if old != nil {
		port = old.Port
	} else {
		port, e = choosePort()
		if e != nil {
			return result{}, e
		}
	}
	r, e := plan(f, node.Host, node.IP, cert, port, old)
	if e != nil {
		return result{}, e
	}
	stage("核对原家庭、五个身份和证书")
	if e = checkHome(ctx, r); e != nil {
		return result{}, e
	}
	if action == "inspect" {
		if active && s != nil && old != nil && verified(s, p) && checkPulse(ctx, *old, false) {
			return status(ctx, m, p, s, *old, node, false), nil
		}
		info := notice(node)
		info.Screen = "ready"
		info.Title = "可以开启手机外出同步"
		info.Text = "已核对原家庭和五个身份。启用时会先制作加密备份，验证通过后再开放同步入口。"
		if old != nil || s != nil {
			info.Title = "检查或恢复外出服务"
			info.Text = "原家庭可用。恢复时会重新核对密钥、备份及开机设置。已更换密钥的身份需要重新扫码。"
			info.Backup = lastSnapshot(p)
			info.Traffic = active
		}
		return info, nil
	}
	if action == "coach-update" {
		if old == nil || s == nil || !active || old.Epoch != r.Epoch || !sameInvites(*old, r) {
			return result{}, errors.New("家庭连接已有变化，请先检查外出同步。未更新问答。")
		}
		action = "restart"
	}
	if action != "install" && action != "rotate" && action != "restart" {
		return result{}, errors.New("未知操作。")
	}
	if action == "rotate" {
		if old == nil || s == nil || !active || labels[role] == "" {
			return result{}, errors.New("请核实要换码的身份。")
		}
		r.Invites[role] = secret()
	}
	if action == "restart" && (s == nil || old == nil || !active) {
		return result{}, errors.New("请先启用服务。")
	}
	stage("校验安装文件与现有网络")
	bin, e := p.stage()
	if e != nil {
		return result{}, e
	}
	created := s == nil
	if created {
		s, e = m.CreateService(product, bin, serviceConfig(bin, mgr.StartManual), "serve")
		if e != nil {
			return result{}, e
		}
	}
	if e = p.prepare(); e != nil {
		if created {
			_ = s.Delete()
		}
		return result{}, e
	}
	if action == "install" {
		stage("制作加密备份，并在独立目录试恢复")
		if e = p.snapshot(ctx, code, dir, r.Family); e != nil {
			if created {
				_ = s.Delete()
			}
			return result{}, e
		}
		stage("确认 Tailscale 开机后无需登录 Windows")
		if e = p.ts.unattended(ctx); e != nil {
			if created {
				_ = s.Delete()
			}
			return result{}, e
		}
	}
	e = activate(ctx, p, s, prev, created, active, bin, r, old, stage)
	if e != nil {
		return result{}, e
	}
	info := status(ctx, m, p, s, r, node, true)
	if action == "rotate" {
		info.Title = labels[role] + "的外出码已更换"
		info.Text = "请只给对应家人重新扫码，旧外出码已失效。"
	}
	return info, nil
}
func activate(ctx context.Context, p paths, s *mgr.Service, prev mgr.Config, created, active bool, bin string, r route, old *route, stage func(string)) (ret error) {
	var previous []byte
	if old != nil {
		raw, e := regular(p.file(), 512<<10)
		if e != nil {
			if created {
				_ = s.Delete()
			}
			return e
		}
		previous = raw
	}
	was := false
	if !created {
		st, e := s.Query()
		if e != nil {
			return e
		}
		was = st.State == svc.Running
	}
	changed, attempted := false, false
	defer func() {
		if ret == nil {
			return
		}
		stage("未通过检查，正在还原外出设置")
		var rollback error
		if attempted && !active {
			clean, cancel := context.WithTimeout(context.Background(), 50*time.Second)
			rollback = p.ts.disable(clean, r)
			cancel()
		}
		rollback = errors.Join(rollback, stop(s))
		if changed {
			if previous != nil {
				rollback = errors.Join(rollback, replace(p.file(), previous))
			} else {
				rollback = errors.Join(rollback, os.Remove(p.file()))
			}
		}
		if created {
			rollback = errors.Join(rollback, s.Delete())
		} else {
			rollback = errors.Join(rollback, s.UpdateConfig(prev))
			if was {
				rollback = errors.Join(rollback, start(s))
			}
		}
		if rollback != nil {
			ret = fmt.Errorf("外出设置需要复核，未改原家庭。%w", errors.Join(ret, rollback))
		}
	}()
	stage("安装独立的外出服务，设置开机启动")
	if !created {
		if e := stop(s); e != nil {
			return e
		}
	}
	if e := saveRoute(p.file(), r); e != nil {
		return e
	}
	changed = true
	if e := s.UpdateConfig(serviceConfig(bin, mgr.StartAutomatic)); e != nil {
		return e
	}
	if e := recovery(s); e != nil {
		return e
	}
	if e := start(s); e != nil {
		return e
	}
	if e := waitBridge(ctx, s, p, r); e != nil {
		return e
	}
	stage("重新启动外出服务并检查五个身份")
	time.Sleep(650 * time.Millisecond)
	if e := stop(s); e != nil {
		return e
	}
	if e := start(s); e != nil {
		return e
	}
	if e := waitBridge(ctx, s, p, r); e != nil {
		return e
	}
	node, e := p.ts.machine(ctx)
	if e != nil {
		return e
	}
	if node.Host != r.Host || node.IP != r.IP {
		return errors.New("设备或网络发生变化，请等稳定后重试。")
	}
	stage("仅启用 HTTPS 443 的小芽同步路径")
	attempted = true
	if e := p.ts.enable(ctx, r); e != nil {
		return e
	}
	activeNow, e := p.ts.acceptable(ctx, &r)
	if e != nil {
		return e
	}
	if !activeNow {
		return errors.New("未确认外出共享。")
	}
	return nil
}
