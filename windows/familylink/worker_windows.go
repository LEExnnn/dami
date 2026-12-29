package main

import (
	"context"
	"errors"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc"
	"golang.org/x/sys/windows/svc/mgr"
	"net"
	"net/http"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

const localService = `NT AUTHORITY\LocalService`

func serviceConfig(file string, kind uint32) mgr.Config {
	return mgr.Config{
		DisplayName: "小芽日记 · 手机外出同步", Description: "通过本机 Tailscale HTTPS 入口接收家人的小芽同步请求，数据仍由 SproutSampleSync 保存。使用 DamiFamily 管理。",
		ServiceStartName: localService, ServiceType: windows.SERVICE_WIN32_OWN_PROCESS, StartType: kind,
		ErrorControl: mgr.ErrorNormal, SidType: windows.SERVICE_SID_TYPE_UNRESTRICTED,
		BinaryPathName: syscall.EscapeArg(file) + " serve",
	}
}
func owned(c mgr.Config, root, pattern string) (string, bool) {
	parts, e := windows.DecomposeCommandLine(c.BinaryPathName)
	if e != nil || len(parts) != 2 || parts[1] != "serve" || !owns(root, parts[0], pattern) ||
		!strings.EqualFold(c.ServiceStartName, localService) || c.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS ||
		c.SidType != windows.SERVICE_SID_TYPE_UNRESTRICTED {
		return "", false
	}
	return parts[0], true
}
func original(m *mgr.Mgr, p paths) (string, error) {
	fail := errors.New("没有检测到正在自动运行的原家庭服务。请先用原来的 07 核对。")
	s, e := m.OpenService(homeName)
	if e != nil {
		return "", fail
	}
	defer s.Close()
	c, e := s.Config()
	if e != nil {
		return "", fail
	}
	path, ok := owned(c, p.homeProgram, homePattern)
	if !ok || c.StartType != mgr.StartAutomatic {
		return "", fail
	}
	if st, e := s.Query(); e != nil || st.State != svc.Running {
		return "", fail
	}
	return filepath.Dir(filepath.Dir(path)), nil
}
func lookup(m *mgr.Mgr, p paths) (*mgr.Service, mgr.Config, error) {
	svcHandle, e := m.OpenService(product)
	if errors.Is(e, windows.ERROR_SERVICE_DOES_NOT_EXIST) {
		return nil, mgr.Config{}, nil
	}
	if e != nil {
		return nil, mgr.Config{}, e
	}
	c, e := svcHandle.Config()
	if _, ok := owned(c, p.program, linkPattern); !ok || e != nil {
		svcHandle.Close()
		return nil, mgr.Config{}, errors.New("发现同名的其他服务，已停止，未修改。")
	}
	return svcHandle, c, nil
}
func verified(s *mgr.Service, p paths) bool {
	c, e := s.Config()
	if e != nil {
		return false
	}
	if _, ok := owned(c, p.program, linkPattern); !ok || c.StartType != mgr.StartAutomatic {
		return false
	}
	if st, e := s.Query(); e != nil || st.State != svc.Running {
		return false
	}
	actions, e := s.RecoveryActions()
	if e != nil || len(actions) < 3 {
		return false
	}
	for _, a := range actions {
		if a.Type != mgr.ServiceRestart {
			return false
		}
	}
	on, e := s.RecoveryActionsOnNonCrashFailures()
	return on && e == nil
}

// Service has its own SID, with read-only access to link.bin. It never needs
// an interactive login, an administrator token or permission on the home DB.
// Accept requests only on the configured loopback mount. If Tailscale / the
// home worker start later, subsequent requests retry the same fixed target.
type bridgeService struct{ p paths }

func (h bridgeService) Execute(_ []string, req <-chan svc.ChangeRequest, state chan<- svc.Status) (bool, uint32) {
	state <- svc.Status{State: svc.StartPending, WaitHint: 15000}
	r, e := readRoute(h.p.file())
	if e != nil {
		return true, 11
	}
	g, e := newGateway(*r)
	if e != nil {
		return true, 12
	}
	defer g.close()
	mt := modelTransport()
	defer mt.CloseIdleConnections()
	g.coach = makeCoach(func() (string, error) { return h.p.readCoach(*r) }, mt)
	var lc net.ListenConfig
	lc.Control = func(_, _ string, c syscall.RawConn) error {
		var err error
		if e := c.Control(func(fd uintptr) { err = windows.SetsockoptInt(windows.Handle(fd), windows.SOL_SOCKET, -5, 1) }); e != nil {
			return e
		}
		return err // SO_EXCLUSIVEADDRUSE
	}
	var l net.Listener
	// Let a previous worker finish closing its own exclusive socket.
	// Never take a different port, use SO_REUSEADDR or route to another app.
	for attempt := 0; attempt < 16; attempt++ {
		l, e = lc.Listen(context.Background(), "tcp4", r.addr())
		if e == nil {
			break
		}
		if !errors.Is(e, windows.WSAEADDRINUSE) && !errors.Is(e, windows.WSAEACCES) {
			return true, 13
		}
		time.Sleep(500 * time.Millisecond)
	}
	if e != nil {
		return true, 13
	}
	server := webServer(g)
	ended := make(chan error, 1)
	go func() { ended <- server.Serve(l) }()
	running := svc.Status{State: svc.Running, Accepts: svc.AcceptShutdown | svc.AcceptStop}
	state <- running
	for {
		select {
		case e := <-ended:
			if !errors.Is(e, http.ErrServerClosed) {
				return true, 14
			}
			return false, 0
		case event, ok := <-req:
			if !ok || event.Cmd == svc.Stop || event.Cmd == svc.Shutdown {
				state <- svc.Status{State: svc.StopPending, WaitHint: 12000}
				ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
				_ = server.Shutdown(ctx)
				cancel()
				_ = server.Close()
				return false, 0
			}
			if event.Cmd == svc.Interrogate {
				state <- running
			}
		}
	}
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
			return errors.New("外出同步服务未启动，请检查端口和本机配置。")
		}
		time.Sleep(350 * time.Millisecond)
	}
	return errors.New("外出同步服务切换超时，请稍候重试。")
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
