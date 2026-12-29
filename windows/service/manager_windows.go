package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc"
	"golang.org/x/sys/windows/svc/mgr"
)

const localService = `NT AUTHORITY\LocalService`
const label = "小芽日记 · 家庭同步"

func config(dir string, kind uint32) mgr.Config {
	return mgr.Config{
		DisplayName: label, ServiceStartName: localService, StartType: kind,
		ErrorControl: mgr.ErrorNormal, ServiceType: windows.SERVICE_WIN32_OWN_PROCESS,
		SidType:        windows.SERVICE_SID_TYPE_UNRESTRICTED,
		Description:    "小芽家庭同步。无需登录 Windows。只使用已配置的家里和 Tailscale 网络。",
		BinaryPathName: syscall.EscapeArg(filepath.Join(dir, hostFile)) + " serve",
	}
}

func (l locations) open(m *mgr.Mgr) (*mgr.Service, mgr.Config, string, error) {
	var c mgr.Config
	s, e := m.OpenService(serviceName)
	if errors.Is(e, windows.ERROR_SERVICE_DOES_NOT_EXIST) {
		return nil, c, "", nil
	}
	if e != nil {
		return nil, c, "", e
	}
	c, e = s.Config()
	if e != nil {
		s.Close()
		return nil, c, "", e
	}
	parts, e := windows.DecomposeCommandLine(c.BinaryPathName)
	if e != nil || len(parts) != 2 || !ownedExe(l.program, parts[0]) || parts[1] != "serve" ||
		!strings.EqualFold(c.ServiceStartName, localService) || c.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS {
		s.Close()
		return nil, c, "", errors.New("发现同名的其他 Windows 服务，未修改。请先核对 SproutSampleSync")
	}
	return s, c, filepath.Dir(filepath.Dir(parts[0])), nil
}
func waitFor(s *mgr.Service, state svc.State) error {
	deadline := time.Now().Add(35 * time.Second)
	for time.Now().Before(deadline) {
		status, e := s.Query()
		if e != nil {
			return e
		}
		if status.State == state {
			return nil
		}
		if state == svc.Running && status.State == svc.Stopped {
			return errors.New("Windows 服务未能启动，请用 02 重新检查安装")
		}
		time.Sleep(350 * time.Millisecond)
	}
	return errors.New("Windows 服务切换超时，请等一分钟再运行 07")
}
func stop(s *mgr.Service) error {
	st, e := s.Query()
	if e != nil {
		return e
	}
	if st.State == svc.Stopped {
		return nil
	}
	if st.State == svc.StartPending {
		if err := waitFor(s, svc.Running); err != nil {
			return err
		}
		st, e = s.Query()
		if e != nil {
			return e
		}
	}
	if st.State != svc.StopPending {
		if _, err := s.Control(svc.Stop); err != nil && !errors.Is(err, windows.ERROR_SERVICE_NOT_ACTIVE) {
			return err
		}
	}
	return waitFor(s, svc.Stopped)
}
func start(s *mgr.Service) error {
	if err := s.Start(); err != nil && !errors.Is(err, windows.ERROR_SERVICE_ALREADY_RUNNING) {
		return err
	}
	return waitFor(s, svc.Running)
}

// Running in SCM means the supervisor is up. For setup/repair confirm that
// a new worker also reached the household and completed a network check.
func (l locations) startChecked(s *mgr.Service) error {
	path := filepath.Join(l.data, "records", "status.json")
	read := func() (string, bool) { b, _ := os.ReadFile(path); return workerSnapshot(b) }
	previous, _ := read()
	if e := start(s); e != nil {
		return e
	}
	deadline := time.Now().Add(45 * time.Second)
	for time.Now().Before(deadline) {
		if id, live := read(); live && id != previous {
			return nil
		}
		st, e := s.Query()
		if e != nil {
			return e
		}
		if st.State == svc.Stopped {
			break
		}
		time.Sleep(350 * time.Millisecond)
	}
	return errors.New("Windows 没有收到新同步进程的确认。请检查原目录权限、空间和旧窗口，再运行 02。原记录会保留")
}
func recovery(s *mgr.Service) error {
	if err := s.SetRecoveryActions([]mgr.RecoveryAction{
		{Type: mgr.ServiceRestart, Delay: 15 * time.Second},
		{Type: mgr.ServiceRestart, Delay: 35 * time.Second},
		{Type: mgr.ServiceRestart, Delay: 2 * time.Minute},
	}, 86400); err != nil {
		return err
	}
	return s.SetRecoveryActionsOnNonCrashFailures(true)
}

// Read back actual SCM settings rather than assuming the computer's policy
// accepted every request. A no-network first boot is a valid service state.
func verifySettings(s *mgr.Service, dir string) error {
	settings, e := s.Config()
	if e != nil {
		return fmt.Errorf("Windows 没能读回启动设置（%w）", e)
	}
	if settings.StartType != mgr.StartAutomatic || settings.SidType != windows.SERVICE_SID_TYPE_UNRESTRICTED ||
		!strings.EqualFold(settings.ServiceStartName, localService) || !strings.EqualFold(settings.BinaryPathName, config(dir, mgr.StartAutomatic).BinaryPathName) {
		return errors.New("开机启动或独立服务身份没有生效。请用 02 重新检查")
	}
	actions, e := s.RecoveryActions()
	if e != nil || len(actions) < 3 {
		return errors.New("Windows 故障恢复设置读取失败，请用 02 检查")
	}
	for _, a := range actions {
		if a.Type != mgr.ServiceRestart {
			return errors.New("故障恢复设置已改变，请运行 02 恢复自动重启")
		}
	}
	if on, e := s.RecoveryActionsOnNonCrashFailures(); e != nil || !on {
		return errors.New("Windows 未启用服务故障后自动重启。请用 02 检查系统策略")
	}
	return nil
}

func (l locations) install(m *mgr.Mgr, s *mgr.Service, old mgr.Config, oldDir string) (dir string, ret error) {
	fmt.Println("准备安装开机版，电脑重启后不用登录。")
	fmt.Println("请先退出旧版 01 或 02 窗口。请只在家中自己的电脑上操作。")
	files, err := readPayload(l.here, payloadDigest)
	if err != nil {
		return "", err
	}
	dir, err = stage(l.here, l.program, files)
	if err != nil {
		return "", err
	}
	home, away, err := l.selectRoutes(dir)
	if err != nil {
		return "", err
	}
	fmt.Println("家里　", home.Name, home.IP)
	fmt.Println("外出　", away.Name, away.IP)
	fmt.Println("将安装 Windows 服务，开启这台电脑上 Tailscale 的无人值守连接，")
	fmt.Println("为专用家庭网络和 Tailscale 添加两条 TCP 8433 规则。接电时请求保持唤醒。")
	fmt.Println("如果电脑上已使用手动版，请确保当前账户是原来创建家庭的账户。")
	fmt.Print("确认按回车继续。输入 Q 取消  ")
	approve, err := answer(os.Stdin)
	if err != nil {
		return "", err
	}
	if approve != "" {
		return "", errors.New("已取消安装")
	}
	// An administrator may have removed the service but kept household data.
	// A missing DB on a repair must never create a new, empty family.
	newStore := s == nil && !exists(l.marker()) && !exists(filepath.Join(l.data, "plan.json"))
	if _, err = l.tailscale("set", "--unattended=true"); err != nil {
		return "", err
	}
	fmt.Println("已开启 Tailscale 无人值守。正在核对数据和服务。")
	isNew := s == nil
	running := false
	if isNew {
		s, err = m.CreateService(serviceName, filepath.Join(dir, hostFile), config(dir, mgr.StartManual), "serve")
		if err != nil {
			return "", err
		}
		defer s.Close()
	} else {
		before, e := s.Query()
		if e != nil {
			return "", e
		}
		running = before.State == svc.Running
		if err = stop(s); err != nil {
			return "", err
		}
	}
	var oldPlan []byte
	var rulesTouched, changedPlan bool
	planFile := filepath.Join(l.data, "plan.json")
	// If setup fails, preserve the last working service and the records.
	// Never delete an existing service, any family or its snapshots on repair.
	defer func() {
		if ret == nil {
			return
		}
		if isNew {
			_ = stop(s)
			_ = s.Delete()
			if rulesTouched {
				_ = l.rules("remove", "", adapter{}, adapter{})
			}
		} else {
			if e := stop(s); e != nil {
				ret = errors.Join(ret, e)
				return
			}
			if e := s.UpdateConfig(old); e != nil {
				ret = errors.Join(ret, e)
			}
			if changedPlan && len(oldPlan) > 0 {
				if e := restorePlan(planFile, oldPlan); e != nil {
					ret = errors.Join(ret, e)
				}
			}
			if rulesTouched && len(oldPlan) > 0 {
				h, a, ok := planNetworks(oldPlan)
				if ok {
					if e := l.rules("set", oldDir, h, a); e != nil {
						ret = errors.Join(ret, e)
					}
				}
			}
			if running {
				if e := start(s); e != nil {
					ret = errors.Join(ret, e)
				}
			}
		}
		fmt.Println("未完成安装。家庭记录已保留。请解决提示后重新双击 02。")
		fmt.Println("Tailscale 的无人值守选项已开启，可在 Tailscale 设置中单独关闭。")
	}()
	if err = l.ensureData(); err != nil {
		return "", err
	}
	if exists(planFile) {
		oldPlan, err = ordinaryFile(planFile)
		if err != nil {
			return "", err
		}
	}
	mode := "existing"
	if newStore {
		mode = "first"
	}
	if err = l.task(dir, "configure", home.IP, away.IP, mode); err != nil {
		return "", err
	}
	changedPlan = true
	if err = os.WriteFile(l.marker(), []byte("SproutSampleSync\r\n"), 0644); err != nil {
		return "", err
	}
	if err = s.UpdateConfig(config(dir, mgr.StartAutomatic)); err != nil {
		return "", err
	}
	if err = recovery(s); err != nil {
		return "", err
	}
	if err = verifySettings(s, dir); err != nil {
		return "", err
	}
	fmt.Println("已核对自动启动与故障恢复。正在配置两条家庭防火墙规则。")
	rulesTouched = true
	if err = l.rules("set", dir, home, away); err != nil {
		return "", err
	}
	if e := l.rules("check", "", adapter{}, adapter{}); e != nil {
		fmt.Println(e)
	}
	if err = l.startChecked(s); err != nil {
		return "", err
	}
	fmt.Println("Windows 已启动开机服务。现在检查两条线路。")
	return dir, nil
}
func restorePlan(path string, body []byte) error {
	tmp, err := os.CreateTemp(filepath.Dir(path), "plan-")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	_, e := tmp.Write(body)
	cerr := tmp.Close()
	if e != nil {
		return e
	}
	if cerr != nil {
		return cerr
	}
	return os.Rename(tmp.Name(), path)
}

func (l locations) handle(action string) (err error) {
	release, e := l.adminLock()
	if e != nil {
		return e
	}
	defer func() {
		if release != nil {
			release()
		}
	}()
	m, e := mgr.Connect()
	if e != nil {
		return e
	}
	defer m.Disconnect()
	s, c, dir, e := l.open(m)
	if e != nil {
		return e
	}
	if s != nil {
		defer func() {
			if s != nil {
				s.Close()
			}
		}()
	}
	unlock := func() {
		if s != nil {
			s.Close()
			s = nil
		}
		release()
		release = nil
	}
	if action == "install" {
		dir, e = l.install(m, s, c, dir)
		if e != nil {
			return e
		}
		unlock()
		return l.task(dir, "welcome")
	}
	if s == nil {
		if action == "remove" {
			if !exists(l.marker()) {
				return errors.New("没有找到已安装的小芽开机服务")
			}
			if e = l.rules("remove", "", adapter{}, adapter{}); e != nil {
				return e
			}
			fmt.Println("开机服务已停用。电脑记录仍保留。")
			return nil
		}
		if (action == "backup" || action == "restore") && exists(l.marker()) {
			if e = trustedDir(l.data); e != nil {
				return errors.New("开机版存储目录异常。请先用 02 修复目录，再从原始备份恢复")
			}
			files, e := readPayload(l.here, payloadDigest)
			if e != nil {
				return e
			}
			stored, e := stage(l.here, l.program, files)
			if e != nil {
				return e
			}
			if e = l.task(stored, action); e != nil {
				return e
			}
			fmt.Println("服务保持停用。需要恢复开机运行时请打开 02。")
			return nil
		}
		return errors.New("还未启用开机同步，双击 02 安装或恢复。已有数据会保留")
	}
	state, e := s.Query()
	if e != nil {
		return e
	}
	switch action {
	case "show":
		if state.State != svc.Running {
			return errors.New("后台没有运行，请先双击 08 重启，仍不行再用 02 修复")
		}
		if c.StartType == mgr.StartAutomatic {
			fmt.Println("Windows 服务　运行中，已设为自动启动。")
			if settingsErr := verifySettings(s, dir); settingsErr != nil {
				fmt.Println(settingsErr)
			}
		} else {
			fmt.Println("后台正在运行，尚未设置开机启动。请用 02 修复。")
		}
		if b, e := l.tailscale("status", "--json"); e == nil {
			_, date, check := identity(b)
			if check != nil {
				fmt.Println(check)
			} else {
				fmt.Println("Tailscale　已登录。")
			}
			if date != "" {
				fmt.Println("电脑的 Tailscale 认证到期日", date)
			}
		} else {
			fmt.Println(e)
		}
		if e = l.rules("check", "", adapter{}, adapter{}); e != nil {
			fmt.Println(e)
		}
		unlock()
		return l.task(dir, action)
	case "backup":
		return l.task(dir, action)
	case "restore", "rotate", "restart":
		if err = stop(s); err != nil {
			return err
		}
		if action != "restart" {
			err = l.task(dir, action)
		}
		if e = l.startChecked(s); e != nil {
			return errors.Join(err, e)
		}
		fmt.Println("后台已重新启动。请双击 07 核对线路和家庭码。")
		return err
	case "remove":
		fmt.Println("将停止并移除小芽的开机服务和它的两条防火墙规则。保留程序和所有家庭记录。")
		fmt.Print("确认请输入 STOP 后回车  ")
		a, e := answer(os.Stdin)
		if e != nil {
			return e
		}
		if a != "STOP" {
			fmt.Println("已取消，服务保持原样。")
			return nil
		}
		if e = stop(s); e != nil {
			return e
		}
		if e = s.Delete(); e != nil {
			return e
		}
		unlock()
		if e = l.rules("remove", "", adapter{}, adapter{}); e != nil {
			return e
		}
		fmt.Println("开机服务已移除。家庭记录保留，双击 02 能恢复。Tailscale 独立运行，需要时请在设置中关闭无人值守。")
		return nil
	}
	return errors.New("请双击对应的编号文件")
}
