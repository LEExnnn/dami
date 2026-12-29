package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"

	"golang.org/x/sys/windows/svc/mgr"
)

// Keep this optional credential independent from the route and its backups.
// An absent or unreadable coach.bin must never prevent the service starting.
type protectedCoach struct {
	Version                  int
	Family, Epoch, Host, Key string
}

func (p paths) coachFile() string { return filepath.Join(p.data, "coach.bin") }
func (p paths) readCoach(r route) (string, error) {
	b, e := regular(p.coachFile(), 16<<10)
	if e != nil {
		return "", e
	}
	data, e := dp(b, false)
	if e != nil {
		return "", e
	}
	defer clear(data)
	var c protectedCoach
	if decodeStrict(data, &c) != nil || c.Version != 1 || c.Family != r.Family || c.Epoch != r.Epoch || c.Host != r.Host || !coachKey.MatchString(c.Key) {
		return "", errors.New("问答设置需要重新核对。")
	}
	return c.Key, nil
}

func (p paths) writeCoach(r route, key string) error {
	if !coachKey.MatchString(key) {
		return errors.New("请检查密钥。")
	}
	b, e := json.Marshal(protectedCoach{1, r.Family, r.Epoch, r.Host, key})
	if e != nil {
		return e
	}
	defer clear(b)
	enc, e := dp(b, true)
	if e != nil {
		return e
	}
	proof, e := dp(enc, false)
	if e != nil {
		return e
	}
	defer clear(proof)
	if !bytes.Equal(b, proof) {
		return errors.New("本机加密核对未通过。")
	}
	// replace first writes, flushes and verifies a temporary file in p.data.
	return replace(p.coachFile(), enc)
}

func (p paths) sameProgram(s *mgr.Service) bool {
	cfg, e := s.Config()
	if e != nil {
		return false
	}
	path, ok := owned(cfg, p.program, linkPattern)
	if !ok {
		return false
	}
	current, e := regular(path, 32<<20)
	if e != nil {
		return false
	}
	source, e := regular(p.exe, 32<<20)
	return e == nil && bytes.Equal(current, source)
}
func (p paths) coachState(r route) string {
	_, e := p.readCoach(r)
	if os.IsNotExist(e) {
		return "off"
	}
	if e != nil {
		return "invalid"
	}
	return "on"
}

// This callback is only reachable via the random, loopback-only admin page.
func (p paths) configureCoach(ctx context.Context, r route, key string) (string, string) {
	const retry = "未修改问答设置。请刷新状态后重试。"
	unlock, e := p.lock()
	if e != nil {
		return "", retry
	}
	defer unlock()
	current, e := oldRoute(p)
	if e != nil || current == nil || r.Family != current.Family || r.Epoch != current.Epoch || r.Probe != current.Probe || r.Host != current.Host {
		return "", retry
	}
	if key == "" {
		if e = os.Remove(p.coachFile()); e != nil && !os.IsNotExist(e) {
			return p.coachState(r), "未能移除密钥。请检查本机权限。"
		}
		return "off", "已移除电脑上的密钥。已发出的提问可能还会返回。"
	}
	m, e := mgr.Connect()
	if e != nil {
		return "", retry
	}
	defer m.Disconnect()
	s, _, e := lookup(m, p)
	if e != nil || s == nil {
		return "", retry
	}
	defer s.Close()
	if !p.sameProgram(s) {
		return "upgrade", "请先更新问答服务。"
	}
	if p.prepare() != nil {
		return "", retry
	}
	if msg := testCoach(ctx, key); msg != "" {
		return p.coachState(r), msg
	}
	if ctx.Err() != nil || p.writeCoach(r, key) != nil {
		return p.coachState(r), retry
	}
	if saved, e := p.readCoach(r); e != nil || saved != key {
		return p.coachState(r), "保存后核对未通过。请移除密钥并重试。"
	}
	return "on", "测试通过，已加密保存。家人打开新版小芽的「照护本」就能问了。"
}
