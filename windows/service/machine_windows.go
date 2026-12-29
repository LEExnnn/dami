package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

type locations struct{ here, program, data, local, ts, ps string }

func locate(interactive bool) (locations, error) {
	var l locations
	exe, e := os.Executable()
	if e != nil {
		return l, e
	}
	l.here = filepath.Dir(filepath.Dir(exe))
	if !strings.EqualFold(exe, filepath.Join(l.here, hostFile)) {
		return l, errors.New("请保持压缩包内的文件名和目录结构")
	}
	pf, e := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if e != nil {
		return l, e
	}
	pd, e := windows.KnownFolderPath(windows.FOLDERID_ProgramData, 0)
	if e != nil {
		return l, e
	}
	system, e := windows.GetSystemDirectory()
	if e != nil {
		return l, e
	}
	l.program = filepath.Join(pf, serviceName)
	l.data = filepath.Join(pd, serviceName)
	l.ts = filepath.Join(pf, "Tailscale", "tailscale.exe")
	l.ps = filepath.Join(system, "WindowsPowerShell", "v1.0", "powershell.exe")
	if interactive {
		user, e := windows.KnownFolderPath(windows.FOLDERID_LocalAppData, 0)
		if e != nil {
			return l, e
		}
		l.local = filepath.Join(user, "SproutSample")
	}
	return l, nil
}
func exists(name string) bool      { _, e := os.Lstat(name); return e == nil || !os.IsNotExist(e) }
func (l locations) marker() string { return filepath.Join(l.program, "managed.txt") }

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
func node(dir string, args ...string) *exec.Cmd {
	binary := filepath.Join(dir, "runtime", "node.exe")
	full := append([]string{"--no-warnings", filepath.Join(dir, "windows", "background.mjs")}, args...)
	cmd := exec.Command(binary, full...)
	cmd.Dir = dir
	cmd.Env = cleanEnv()
	return cmd
}
func (l locations) task(dir, cmd string, args ...string) error {
	argv := append([]string{cmd, l.data, l.local}, args...)
	c := node(dir, argv...)
	c.Stdin = os.Stdin
	c.Stdout = os.Stdout
	c.Stderr = os.Stderr
	if e := c.Run(); e != nil {
		return fmt.Errorf("操作未完成，请看上方提示（%w）", e)
	}
	return nil
}

// The root is admin-owned and readable by the per-service SID. Only records
// grants Modify. No other LocalService process is included in the ACL.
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
func (l locations) ensureData() error {
	sid, _, _, err := windows.LookupSID("", `NT SERVICE\`+serviceName)
	if err != nil {
		return fmt.Errorf("未能确认开机服务身份（%w）", err)
	}
	if err = privateDir(l.data, sid.String(), "0x1200a9"); err != nil {
		return err
	}
	return privateDir(filepath.Join(l.data, "records"), sid.String(), "0x1301bf")
}
func (l locations) adminLock() (func(), error) {
	if !exists(l.program) {
		// A protected Program Files subdirectory. Allow read/execute for the
		// service and for the manual launchers to detect the migration marker.
		if e := privateDir(l.program, "AU", "0x1200a9"); e != nil {
			return nil, e
		}
	}
	if e := trustedDir(l.program); e != nil {
		return nil, e
	}
	name, _ := windows.UTF16PtrFromString(filepath.Join(l.program, "setup.lock"))
	h, e := windows.CreateFile(name, windows.GENERIC_READ|windows.GENERIC_WRITE, 0, nil, windows.OPEN_ALWAYS, windows.FILE_ATTRIBUTE_NORMAL, 0)
	if e != nil {
		return nil, errors.New("已有一个管理操作正在运行，请等它结束后再试")
	}
	return func() { _ = windows.CloseHandle(h) }, nil
}

func (l locations) tailscale(args ...string) ([]byte, error) {
	if !exists(l.ts) {
		return nil, errors.New("请先从 Tailscale 官网安装 Windows 版，再登录家庭网络")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, l.ts, args...)
	cmd.Dir = filepath.Dir(l.ts)
	cmd.Env = cleanEnv()
	b, err := cmd.Output()
	if err != nil {
		return nil, errors.New("Tailscale 未连接或拒绝修改。请用原 Windows 管理员账户登录家庭 Tailscale")
	}
	return b, nil
}
func (l locations) selectRoutes(dir string) (adapter, adapter, error) {
	b, err := l.tailscale("status", "--json")
	if err != nil {
		return adapter{}, adapter{}, err
	}
	ip, date, err := identity(b)
	if err != nil {
		return adapter{}, adapter{}, err
	}
	if date != "" {
		fmt.Println("电脑的 Tailscale 认证到期日", date, "。届时请家长确认登录。")
	}
	b, err = node(dir, "scan").Output()
	var n routes
	if err != nil || json.Unmarshal(b, &n) != nil || len(n.Home) == 0 {
		return adapter{}, adapter{}, errors.New("没有找到家里的网络，请先连家庭 Wi-Fi 或网线，确认已完整解压")
	}
	choice := 1
	if len(n.Home) > 1 {
		fmt.Println("请选择和手机连在一起的家里网络。")
		for i, item := range n.Home {
			fmt.Println(lineFor(i+1, item))
		}
		fmt.Print("输入序号并按回车  ")
		s, e := answer(os.Stdin)
		if e != nil {
			return adapter{}, adapter{}, e
		}
		choice, _ = strconv.Atoi(s)
	}
	return selectNetwork(n, ip, choice)
}

// Do not interpolate any adapter names or paths into PowerShell code. Rules
// target only the installed runtime, a single port, and the selected networks.
const firewallScript = `
$ErrorActionPreference = 'Stop'
$WarningPreference = 'SilentlyContinue'
$ProgressPreference = 'SilentlyContinue'
$group = 'SproutSampleSync'
$mode = $env:DAMI_RULE_ACTION
if($mode -notin 'set','remove','check'){throw 'action'}
$pair = @('SproutSampleSync-Home','SproutSampleSync-Away')
foreach($id in $pair) {
    $old = Get-NetFirewallRule -PolicyStore PersistentStore -Name $id -ErrorAction SilentlyContinue
    if($old -and ($old.Group -ne $group)){throw 'name already in use'}
}
if($mode -eq 'check'){
    $saved = @(Get-NetFirewallRule -PolicyStore ActiveStore -Group $group -ErrorAction SilentlyContinue |
        Where-Object { ($_.Name -in $pair) -and $_.Enabled -eq 'True' -and $_.Action -eq 'Allow' })
    if($saved.Count -ne 2){throw 'missing rules'}
    exit 0
}
if($mode -eq 'set'){
    $cfg = @{Group=$group;PolicyStore='PersistentStore';Direction='Inbound';Action='Allow';Enabled='True';Program=$env:DAMI_NODE;Protocol='TCP';LocalPort=8433;EdgeTraversalPolicy='Block'}
    $familyAdapter = $env:DAMI_HOME
    $away = $env:DAMI_AWAY
    $private = @(Get-NetConnectionProfile -InterfaceAlias $familyAdapter -ErrorAction SilentlyContinue |
        Where-Object { $_.NetworkCategory -eq 'Private' })
}
foreach($id in $pair) {
    $old = Get-NetFirewallRule -PolicyStore PersistentStore -Name $id -ErrorAction SilentlyContinue
    if($old){$old | Remove-NetFirewallRule}
}
if($mode -eq 'set'){
    New-NetFirewallRule @cfg -Name $pair[0] -DisplayName 'SproutSampleSync Home' -Profile Private -InterfaceAlias $familyAdapter -RemoteAddress LocalSubnet | Out-Null
    New-NetFirewallRule @cfg -Name $pair[1] -DisplayName 'SproutSampleSync Tailscale' -Profile Any -InterfaceAlias $away -LocalAddress $env:DAMI_TAIL_IP -RemoteAddress '100.64.0.0/10' | Out-Null
    if(-not $private){Write-Output 'CHECK_PRIVATE_NETWORK'}
}
`

func (l locations) rules(action, dir string, h, a adapter) error {
	ctx, cancel := context.WithTimeout(context.Background(), 75*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, l.ps, "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", firewallScript)
	cmd.Dir = filepath.Dir(l.ps)
	cmd.Env = append(cleanEnv(), "DAMI_RULE_ACTION="+action, "DAMI_NODE="+filepath.Join(dir, "runtime", "node.exe"),
		"DAMI_HOME="+h.Name, "DAMI_AWAY="+a.Name, "DAMI_TAIL_IP="+a.IP)
	b, e := cmd.Output()
	if e != nil {
		return errors.New("未能确认小芽的两条 Windows 防火墙规则。请检查系统策略和网络，再运行 02。请勿关闭防火墙")
	}
	if strings.Contains(string(b), "CHECK_PRIVATE_NETWORK") {
		fmt.Println("提醒　只在自己家可信的网络里，将 Windows 网络类型设为「专用」。公共网络不放行家里线路。")
	}
	return nil
}
