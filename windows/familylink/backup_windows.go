package main

import (
	"bytes"
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"time"
)

//go:embed snapshot.mjs
var archiveScript []byte

var packageFiles = map[string]string{
	"runtime/node.exe":  "48d1892809ac34d21aed7b21b3fbf6d6a4273b34a6637215e02f2d8fcefcb38e",
	"server/app.mjs":    "56ee7cc478fc84ebd0cf490575c74ddcb930fdd51c16a88f34ab6f7c1e9827e2",
	"server/backup.mjs": "33fd3b3d6dbb8824e7bd021b1398091ad586665561b33cb2e0e328efb92841ba",
}

func verifyPackage(code string) error {
	fail := errors.New("原开机版程序与已验证的安装包不符。未执行备份或接入。")
	for _, dir := range []string{code, filepath.Join(code, "runtime"), filepath.Join(code, "server")} {
		if plainDir(dir) != nil {
			return fail
		}
	}
	for name, expected := range packageFiles {
		data, err := regular(filepath.Join(code, name), 125<<20)
		if err != nil || hash(data) != expected {
			return fail
		}
	}
	return nil
}
func (p paths) snapshot(ctx context.Context, code, source, id string) error {
	// The .dami file is in the existing portable backup format. Its random
	// passphrase stays in a second file, machine sealed, readable by admins only.
	if err := verifyPackage(code); err != nil {
		return err
	}
	fail := errors.New("安装前备份或还原验证未通过。未开通新入口，请检查磁盘空间。")
	folder, e := os.MkdirTemp(p.vault(), "snapshot-"+time.Now().Format("20060102-150405")+"-")
	if e != nil {
		return fail
	}
	ok := false
	defer func() {
		if !ok {
			_ = os.RemoveAll(folder)
		}
	}()
	script := filepath.Join(folder, "snapshot.mjs")
	if e = writeNew(script, archiveScript); e != nil {
		return fail
	}
	defer os.Remove(script)
	pass := secret()
	data, e := dp([]byte(pass), true)
	if e != nil {
		return fail
	}
	if e = writeNew(filepath.Join(folder, "password.bin"), data); e != nil {
		return fail
	}
	check, e := dp(data, false)
	if e != nil || string(check) != pass {
		return fail
	}
	clear(check)
	req, _ := json.Marshal(map[string]string{"phrase": pass, "id": id})
	defer clear(req)
	cctx, cancel := context.WithTimeout(ctx, 2*time.Minute)
	defer cancel()
	cmd := exec.CommandContext(cctx, filepath.Join(code, "runtime", "node.exe"), "--no-warnings", script, code, source, folder)
	executableEnv(cmd)
	cmd.Dir = code
	cmd.Env = append(cmd.Env, "NODE_NO_WARNINGS=1")
	cmd.Stdin = bytes.NewReader(req)
	b, e := cmd.Output()
	if e != nil {
		return fail
	}
	var h struct {
		Version   int
		Encrypted string
	}
	if json.Unmarshal(b, &h) != nil || h.Version != 2 || len(h.Encrypted) < 100 {
		return fail
	}
	if e = writeNew(filepath.Join(folder, "before-link.dami"), b); e != nil {
		return fail
	}
	ok = true
	return nil
}
