package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"golang.org/x/sys/windows"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"syscall"
	"unsafe"
)

type paths struct {
	program, homeProgram, data, home, exe string
	ts                                    cli
}

func locate() (paths, error) {
	pf, e := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if e != nil {
		return paths{}, e
	}
	pd, e := windows.KnownFolderPath(windows.FOLDERID_ProgramData, 0)
	if e != nil {
		return paths{}, e
	}
	exe, e := os.Executable()
	if e != nil {
		return paths{}, e
	}
	return paths{program: filepath.Join(pf, product), homeProgram: filepath.Join(pf, homeName), data: filepath.Join(pd, product),
		home: filepath.Join(pd, homeName), exe: exe, ts: cli{filepath.Join(pf, "Tailscale", "tailscale.exe")}}, nil
}
func (p paths) vault() string   { return filepath.Join(p.data, "backup") }
func (p paths) file() string    { return filepath.Join(p.data, "link.bin") }
func (p paths) records() string { return filepath.Join(p.home, "records") }
func (p paths) lock() (func(), error) {
	if err := trustedDir(p.homeProgram); err != nil {
		return nil, err
	}
	name, e := windows.UTF16PtrFromString(filepath.Join(p.homeProgram, "setup.lock"))
	if e != nil {
		return nil, e
	}
	h, e := windows.CreateFile(name, windows.GENERIC_READ|windows.GENERIC_WRITE, 0, nil, windows.OPEN_ALWAYS, windows.FILE_ATTRIBUTE_NORMAL, 0)
	if e != nil {
		return nil, errors.New("已有家庭管理操作进行中，请等它结束。")
	}
	return func() { _ = windows.CloseHandle(h) }, nil
}
func executableEnv(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: windows.CREATE_NO_WINDOW}
	cmd.Env = cleanEnv()
}
func blob(b []byte) windows.DataBlob { return windows.DataBlob{Size: uint32(len(b)), Data: &b[0]} }
func dp(b []byte, seal bool) ([]byte, error) {
	if len(b) == 0 || len(b) > 512*1024 {
		return nil, errors.New("外出密钥文件不完整。")
	}
	input := blob(b)
	var out windows.DataBlob
	var e error
	if seal {
		e = windows.CryptProtectData(&input, nil, nil, 0, nil, windows.CRYPTPROTECT_LOCAL_MACHINE|windows.CRYPTPROTECT_UI_FORBIDDEN, &out)
	} else {
		e = windows.CryptUnprotectData(&input, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &out)
	}
	runtime.KeepAlive(b)
	if e != nil || out.Data == nil || out.Size == 0 {
		return nil, errors.New("无法读取这台电脑保护的连接凭据。")
	}
	defer windows.LocalFree(windows.Handle(unsafe.Pointer(out.Data)))
	src := unsafe.Slice(out.Data, int(out.Size))
	defer clear(src)
	return bytes.Clone(src), nil
}
func plainDir(path string) error {
	n, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return e
	}
	a, e := windows.GetFileAttributes(n)
	if e != nil {
		return e
	}
	if a&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 || a&windows.FILE_ATTRIBUTE_DIRECTORY == 0 {
		return errors.New("发现异常目录，已停止。")
	}
	return nil
}
func regular(path string, n int64) ([]byte, error) {
	fi, e := os.Lstat(path)
	if e != nil {
		return nil, e
	}
	if !fi.Mode().IsRegular() || fi.Size() > n || fi.Size() == 0 {
		return nil, errors.New("文件不完整，已停止。")
	}
	return os.ReadFile(path)
}
func writeNew(path string, data []byte) error {
	f, e := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if e != nil {
		return e
	}
	_, e = f.Write(data)
	if e == nil {
		e = f.Sync()
	}
	e2 := f.Close()
	if e == nil {
		e = e2
	}
	if e != nil {
		_ = os.Remove(path)
		return e
	}
	back, e := regular(path, int64(len(data)))
	if e != nil || !bytes.Equal(back, data) {
		_ = os.Remove(path)
		return errors.New("写入校验未通过。")
	}
	return nil
}
func replace(path string, b []byte) error {
	tmp := path + "." + secret()[:16] + ".tmp"
	if e := writeNew(tmp, b); e != nil {
		return e
	}
	defer os.Remove(tmp)
	return os.Rename(tmp, path)
}
func readRoute(path string) (*route, error) {
	b, e := regular(path, 512*1024)
	if e != nil {
		return nil, e
	}
	plain, e := dp(b, false)
	if e != nil {
		return nil, e
	}
	defer clear(plain)
	var r route
	if e = decodeStrict(plain, &r); e != nil {
		return nil, e
	}
	// Loading an expired cert is allowed for the manager, so repair and
	// shutdown remain possible. The worker always calls validate().
	if r.Version != 1 || !nodeDNS.MatchString(r.Host) || r.Port < 21000 || r.Port >= 44000 || !validID.MatchString(r.Family) || !isKey(r.Probe) {
		return nil, errors.New("外出设置格式异常。")
	}
	return &r, nil
}
func saveRoute(path string, r route) error {
	if e := r.validate(); e != nil {
		return e
	}
	b, e := json.Marshal(r)
	if e != nil {
		return e
	}
	defer clear(b)
	data, e := dp(b, true)
	if e != nil {
		return e
	}
	return replace(path, data)
}
func (p paths) source(m machine) (string, family, string, error) {
	bad := errors.New("未能核对原来的家庭和网络，请先用原版 07 检查开机服务。")
	fail := func() (string, family, string, error) { return "", family{}, "", bad }
	if trustedDir(p.home) != nil || trustedDir(p.records()) != nil {
		return fail()
	}
	raw, e := regular(filepath.Join(p.home, "plan.json"), 64000)
	var plan struct {
		Version int
		Away    struct{ IP string }
	}
	if e != nil || json.Unmarshal(raw, &plan) != nil || plan.Version != 1 || plan.Away.IP != m.IP {
		return fail()
	}
	name, e := regular(filepath.Join(p.records(), "active.txt"), 128)
	folder := strings.TrimSpace(string(name))
	if e != nil || (folder != "first" && (!strings.HasPrefix(folder, "recovered-") || !validID.MatchString(strings.TrimPrefix(folder, "recovered-")))) {
		return fail()
	}
	dir := filepath.Join(p.records(), folder)
	if plainDir(dir) != nil {
		return fail()
	}
	var f family
	a, e := regular(filepath.Join(dir, "family.json"), 8192)
	if e != nil || json.Unmarshal(a, &f) != nil || !validID.MatchString(f.ID) {
		return fail()
	}
	var leaf struct{ Cert string }
	b, e := regular(filepath.Join(dir, "link-"+m.IP+".json"), 32768)
	if e != nil || json.Unmarshal(b, &leaf) != nil {
		return fail()
	}
	fi, e := os.Lstat(filepath.Join(dir, "dami.sqlite"))
	if e != nil || !fi.Mode().IsRegular() || fi.Size() == 0 {
		return fail()
	}
	return dir, f, leaf.Cert, nil
}
func (p paths) prepare() error {
	sid, _, _, e := windows.LookupSID("", `NT SERVICE\`+product)
	if e != nil {
		return errors.New("Windows 未能识别外出服务账户。")
	}
	if e = privateDir(p.data, sid.String(), "0x1200a9"); e != nil {
		return e
	}
	return privateDir(p.vault(), "BA", "FA")
}
func (p paths) stage() (string, error) {
	if e := privateDir(p.program, "AU", "0x1200a9"); e != nil {
		return "", e
	}
	b, e := regular(p.exe, 32<<20)
	if e != nil {
		return "", e
	}
	dst := filepath.Join(p.program, "v-"+hash(b)[:20])
	if e = privateDir(dst, "AU", "0x1200a9"); e != nil {
		return "", e
	}
	bin := filepath.Join(dst, exeName)
	if existing, e := regular(bin, 32<<20); os.IsNotExist(e) {
		if e = writeNew(bin, b); e != nil {
			return "", e
		}
	} else if e != nil || !bytes.Equal(existing, b) {
		return "", errors.New("外出程序校验失败，未覆盖现有版本。")
	}
	return bin, nil
}
func owns(root, path, pattern string) bool {
	rel, e := filepath.Rel(root, path)
	return e == nil && filepath.IsAbs(path) && regexp.MustCompile(pattern).MatchString(filepath.ToSlash(rel))
}

const linkPattern = "(?i)^v-[0-9a-f]{20}/DamiFamily[.]exe$"
const homePattern = "(?i)^v-[0-9a-f]{20}/runtime/DamiService[.]exe$"

func cleanEnv() []string {
	win, _ := windows.GetWindowsDirectory()
	system, _ := windows.GetSystemDirectory()
	env := []string{"SystemRoot=" + win, "WINDIR=" + win, "PATH=" + system + ";" + win + ";" + filepath.Join(system, "WindowsPowerShell", "v1.0"),
		"PSModulePath=" + filepath.Join(system, "WindowsPowerShell", "v1.0", "Modules")}
	for _, k := range []string{"SystemDrive", "PROGRAMFILES", "LOCALAPPDATA", "USERPROFILE", "USERNAME", "PROGRAMDATA", "APPDATA", "ALLUSERSPROFILE", "TEMP", "TMP", "COMPUTERNAME", "PUBLIC", "PROCESSOR_ARCHITECTURE", "NUMBER_OF_PROCESSORS", "PATHEXT", "COMMONPROGRAMFILES", "COMSPEC"} {
		if v := os.Getenv(k); v != "" {
			env = append(env, k+"="+v)
		}
	}
	return env
}
func directoryPolicy(sid, rights string) string {
	return "O:BAD:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;" + rights + ";;;" + sid + ")"
}
func privateDir(path, sid, rights string) error {
	sddl := directoryPolicy(sid, rights)
	desc, e := windows.SecurityDescriptorFromString(sddl)
	if e != nil {
		return e
	}
	sa := windows.SecurityAttributes{SecurityDescriptor: desc}
	sa.Length = uint32(unsafe.Sizeof(sa))
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return err
	}
	e = windows.CreateDirectory(p, &sa)
	runtime.KeepAlive(desc)
	if e == nil {
		return nil
	}
	if !errors.Is(e, windows.ERROR_ALREADY_EXISTS) {
		return e
	}
	if e = trustedDir(path); e != nil {
		return e
	}
	dacl, _, err := desc.DACL()
	if err != nil {
		return err
	}
	e = windows.SetNamedSecurityInfo(path, windows.SE_FILE_OBJECT,
		windows.DACL_SECURITY_INFORMATION|windows.PROTECTED_DACL_SECURITY_INFORMATION, nil, nil, dacl, nil)
	runtime.KeepAlive(desc)
	return e
}
func trustedDir(path string) error {
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return err
	}
	attr, err := windows.GetFileAttributes(p)
	if err != nil {
		return err
	}
	if attr&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 || attr&windows.FILE_ATTRIBUTE_DIRECTORY == 0 {
		return errors.New("安装目录指向链接或不是普通文件夹，已停止")
	}
	sd, err := windows.GetNamedSecurityInfo(path, windows.SE_FILE_OBJECT, windows.OWNER_SECURITY_INFORMATION)
	if err != nil {
		return err
	}
	owner, _, err := sd.Owner()
	if err != nil {
		return err
	}
	if !owner.IsWellKnown(windows.WinBuiltinAdministratorsSid) && !owner.IsWellKnown(windows.WinLocalSystemSid) {
		return errors.New("安装目录所属账户异常，未覆盖任何记录。请先核对原有安装")
	}
	return nil
}
