package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/netip"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

var payloadDigest string // supplied only by the release builder
const manifestFile = "runtime/payload.sha256"
const hostFile = "runtime/DamiService.exe"

var codeFiles = []string{
	"runtime/node.exe",
	"runtime/LICENSE",
	"runtime/GO-NOTICES.txt",
	"windows/background.mjs",
	"windows/service-data.mjs",
	"windows/home.mjs",
	"windows/network.mjs",
	"windows/libs.cjs",
	"windows/THIRD-PARTY-NOTICES.txt",
	"server/app.mjs",
	"server/backup.mjs",
}

func digest(b []byte) string {
	v := sha256.Sum256(b)
	return hex.EncodeToString(v[:])
}
func ordinaryFile(path string) ([]byte, error) {
	f, e := os.Lstat(path)
	if e != nil || !f.Mode().IsRegular() {
		return nil, errors.New("找不到完整的程序文件，请先全部解压")
	}
	if f.Size() > 180<<20 {
		return nil, errors.New("程序文件过大，请从原来的安装包重新解压")
	}
	return os.ReadFile(path)
}

// Verify the developer-built allow list embedded in the executable. Only fixed
// paths and the exact bytes checked here can enter the installed runtime.
func readPayload(base, want string) (map[string][]byte, error) {
	fail := errors.New("安装包校验失败。请使用没有改动过的完整压缩包")
	b, e := ordinaryFile(filepath.Join(base, manifestFile))
	if e != nil || digest(b) != want {
		return nil, fail
	}
	lines := strings.Split(strings.TrimSuffix(string(b), "\n"), "\n")
	if len(lines) != len(codeFiles) {
		return nil, fail
	}
	files := map[string][]byte{manifestFile: b}
	for i, name := range codeFiles {
		data, err := ordinaryFile(filepath.Join(base, name))
		if err != nil || lines[i] != digest(data)+"  "+name {
			return nil, fail
		}
		files[name] = data
	}
	return files, nil
}
func stage(base, root string, files map[string][]byte) (string, error) {
	// Every update uses a new directory. Never replace a running worker.
	myself, e := ordinaryFile(filepath.Join(base, hostFile))
	if e != nil {
		return "", e
	}
	version := "v-" + digest(myself)[:20]
	dir := filepath.Join(root, version)
	files[hostFile] = myself
	if existing, err := os.Lstat(dir); err == nil {
		if !existing.IsDir() || existing.Mode()&os.ModeSymlink != 0 {
			return "", errors.New("程序目录异常，请使用新的解压目录")
		}
		for name, expected := range files {
			b, err := ordinaryFile(filepath.Join(dir, name))
			if err != nil || digest(b) != digest(expected) {
				return "", errors.New("已装文件不完整，请先保留记录并联系家人检查程序目录")
			}
		}
		return dir, nil
	}
	temp, err := os.MkdirTemp(root, "install-")
	if err != nil {
		return "", err
	}
	defer os.RemoveAll(temp)
	for name, data := range files {
		dst := filepath.Join(temp, name)
		if err = os.MkdirAll(filepath.Dir(dst), 0755); err != nil {
			return "", err
		}
		if err = os.WriteFile(dst, data, 0755); err != nil {
			return "", err
		}
		actual, err := ordinaryFile(dst)
		if err != nil || digest(actual) != digest(data) {
			return "", errors.New("复制校验失败，未更新服务")
		}
	}
	if err = os.Rename(temp, dir); err != nil {
		return "", err
	}
	return dir, nil
}
func ownedExe(root, path string) bool {
	rel, e := filepath.Rel(root, path)
	if e != nil || !filepath.IsAbs(path) {
		return false
	}
	return regexp.MustCompile(`(?i)^v-[0-9a-f]{20}/runtime/DamiService\.exe$`).MatchString(filepath.ToSlash(rel))
}

type adapter struct{ Name, IP string }
type routes struct{ Home, Away []adapter }
type tsInfo struct {
	BackendState string
	TailscaleIPs []string
	Self         *struct {
		TailscaleIPs []string
		Online       *bool
		KeyExpiry    string
		Expired      bool
	}
}

var tailRange = netip.MustParsePrefix("100.64.0.0/10")

func identity(b []byte) (string, string, error) {
	var s tsInfo
	if json.Unmarshal(b, &s) != nil || s.BackendState != "Running" || s.Self == nil ||
		s.Self.Expired || (s.Self.Online != nil && !*s.Self.Online) {
		return "", "", errors.New("请先在这台电脑上登录家庭 Tailscale 并连接成功，再运行 02")
	}
	ips := s.Self.TailscaleIPs
	if len(ips) == 0 {
		ips = s.TailscaleIPs
	}
	for _, ip := range ips {
		addr, e := netip.ParseAddr(ip)
		if e == nil && tailRange.Contains(addr) {
			expiry := ""
			if when, err := time.Parse(time.RFC3339Nano, s.Self.KeyExpiry); err == nil && !when.IsZero() {
				expiry = when.Local().Format("2006-01-02")
			}
			return ip, expiry, nil
		}
	}
	return "", "", errors.New("Tailscale 没有分配电脑的外出地址，请先连接")
}
func selectNetwork(n routes, ip string, choice int) (adapter, adapter, error) {
	fail := func(text string) (adapter, adapter, error) { return adapter{}, adapter{}, errors.New(text) }
	if choice < 1 || choice > len(n.Home) {
		return fail("请选择手机也能连到的家里网络")
	}
	home := n.Home[choice-1]
	validName := func(s string) bool { return s != "" && !strings.ContainsAny(s, "*?[]\r\n\x00") && len(s) < 256 }
	addr, err := netip.ParseAddr(home.IP)
	if err != nil || !addr.Is4() || !addr.IsPrivate() || !validName(home.Name) {
		return fail("请检查家里的网卡和地址")
	}
	for _, tail := range n.Away {
		a, e := netip.ParseAddr(tail.IP)
		if e == nil && tailRange.Contains(a) && tail.IP == ip && strings.Contains(strings.ToLower(tail.Name), "tailscale") && validName(tail.Name) && tail.Name != home.Name {
			return home, tail, nil
		}
	}
	return fail("没有找到和 Tailscale 登录一致的网络，请等它连接后再试")
}
func planNetworks(b []byte) (adapter, adapter, bool) {
	var n struct{ Home, Away adapter }
	if json.Unmarshal(b, &n) != nil {
		return adapter{}, adapter{}, false
	}
	h, a, e := selectNetwork(routes{[]adapter{n.Home}, []adapter{n.Away}}, n.Away.IP, 1)
	return h, a, e == nil
}
func workerSnapshot(body []byte) (string, bool) {
	var status struct {
		ID         string
		Home, Away struct{ Status string }
	}
	if json.Unmarshal(body, &status) != nil || status.ID == "" {
		return "", false
	}
	active := func(state string) bool { return state != "" && state != "STOP" }
	return status.ID, active(status.Home.Status) && active(status.Away.Status)
}

func lineFor(i int, item adapter) string {
	return fmt.Sprintf("%d　%s　%s", i, item.Name, item.IP)
}
