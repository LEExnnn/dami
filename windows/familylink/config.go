// SproutSampleLink keeps the released app and the existing SproutSampleSync family.
// The Windows manager snapshots just the current address, public certificate,
// family ID and five upstream credentials. The worker never opens the database.
package main

import (
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"math/big"
	"net"
	"net/netip"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const apiPath = "/v1/sync"
const version = "1.1.0"
const product = "SproutSampleLink"
const homeName = "SproutSampleSync"
const exeName = "DamiFamily.exe"
const nodeURL = "https://"

var roles = []string{"careone", "caretwo", "viewer", "ownerone", "ownertwo"}
var labels = map[string]string{"careone": "照护甲", "caretwo": "照护乙", "viewer": "观察员", "ownerone": "管理甲", "ownertwo": "管理乙"}
var validID = regexp.MustCompile("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
var nodeDNS = regexp.MustCompile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.ts\\.net$")
var tailRange = netip.MustParsePrefix("100.64.0.0/10")

type route struct {
	Version       int
	Family, Epoch string
	Host          string
	IP            string
	Port          int
	Cert          string // Public leaf only. The private key stays with SproutSampleSync.
	Keys          map[string]string
	Invites       map[string]string
	Probe         string
}
type family struct {
	ID, Epoch string
	Tokens    map[string]string
}

func secret() string {
	v := make([]byte, 32)
	if _, err := rand.Read(v); err != nil {
		panic("random source unavailable")
	}
	return base64.RawURLEncoding.EncodeToString(v)
}
func isKey(s string) bool {
	b, err := base64.RawURLEncoding.Strict().DecodeString(s)
	return len(s) == 43 && err == nil && len(b) == 32
}
func (r route) addr() string    { return net.JoinHostPort("127.0.0.1", strconv.Itoa(r.Port)) }
func (r route) target() string  { return "http://" + r.addr() + apiPath }
func (r route) url() string     { return nodeURL + r.Host }
func (r route) backend() string { return "https://" + r.IP + ":8433" }
func (r route) code(role string) string {
	if labels[role] == "" || !isKey(r.Invites[role]) {
		return ""
	}
	return strings.Join([]string{"DM1", r.url(), role, r.Invites[role], ""}, "|")
}
func (r route) leaf() (*x509.Certificate, error) {
	pemBytes, tail := pem.Decode([]byte(r.Cert))
	if pemBytes == nil || pemBytes.Type != "CERTIFICATE" || len(bytes.TrimSpace(tail)) != 0 {
		return nil, errors.New("请先用原来的 07 检查证书。")
	}
	cert, e := x509.ParseCertificate(pemBytes.Bytes)
	if e != nil || cert.VerifyHostname(r.IP) != nil || !cert.NotAfter.After(time.Now()) || cert.NotBefore.After(time.Now()) {
		return nil, errors.New("原服务证书或地址有变化，请先用 07 检查。")
	}
	return cert, nil
}
func (r route) validate() error {
	bad := errors.New("外出配置不完整，已停止。请由家长核实原家庭后修复。")
	if r.Version != 1 || !validID.MatchString(r.Family) || (r.Epoch != "" && !validID.MatchString(r.Epoch)) || r.Port < 21000 || r.Port >= 44000 || !nodeDNS.MatchString(r.Host) {
		return bad
	}
	ip, err := netip.ParseAddr(r.IP)
	if err != nil || !ip.Is4() || !tailRange.Contains(ip) || ip.String() != r.IP {
		return bad
	}
	if len(r.Keys) != len(roles) || len(r.Invites) != len(roles) || !isKey(r.Probe) {
		return bad
	}
	used := map[string]bool{r.Probe: true}
	for _, role := range roles {
		for _, k := range []string{r.Keys[role], r.Invites[role]} {
			if !isKey(k) || used[k] {
				return bad
			}
			used[k] = true
		}
	}
	_, err = r.leaf()
	return err
}

// A new credential is mandatory after upstream rotation, restoration or a DNS
// identity change. A normal reinstall keeps the same QR for unaffected people.
func plan(f family, host, ip, cert string, port int, old *route) (route, error) {
	r := route{Version: 1, Family: f.ID, Epoch: f.Epoch, Keys: f.Tokens, Invites: map[string]string{}, Host: host, IP: ip, Cert: cert, Port: port, Probe: secret()}
	if old != nil {
		if old.Family != f.ID {
			return route{}, errors.New("电脑上换了家庭，未连接另一家人的记录。")
		}
		if old.Host != host {
			return route{}, errors.New("这台电脑的 Tailscale 域名变了，请先停用旧入口并核对账号。")
		}
		r.Port = old.Port
	}
	for _, k := range roles {
		r.Invites[k] = secret()
		if old != nil && old.Keys[k] == f.Tokens[k] && old.Epoch == f.Epoch {
			r.Invites[k] = old.Invites[k]
		}
	}
	return r, r.validate()
}
func choosePort() (int, error) {
	for i := 0; i < 30; i++ {
		n, err := rand.Int(rand.Reader, big.NewInt(23000))
		if err != nil {
			return 0, err
		}
		p := int(n.Int64()) + 21000
		l, err := net.Listen("tcp4", fmt.Sprintf("127.0.0.1:%d", p))
		if err == nil {
			_ = l.Close()
			return p, nil
		}
	}
	return 0, errors.New("未找到空闲的本机端口。")
}
func hash(b []byte) string { return fmt.Sprintf("%x", sha256.Sum256(b)) }
func decodeStrict(b []byte, v any) error {
	d := json.NewDecoder(bytes.NewReader(b))
	d.DisallowUnknownFields()
	if !json.Valid(b) || d.Decode(v) != nil {
		return errors.New("配置格式不符，请检查已有安装。")
	}
	return nil
}
