package main

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"syscall"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc"
)

const serviceName = "SproutSampleSync"

type handler struct{ loc locations }

func containChild(pid int) (func(), error) {
	job, err := windows.CreateJobObject(nil, nil)
	if err != nil {
		return nil, err
	}
	release := func() { _ = windows.CloseHandle(job) }
	info := windows.JOBOBJECT_EXTENDED_LIMIT_INFORMATION{}
	info.BasicLimitInformation.LimitFlags = windows.JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
	_, err = windows.SetInformationJobObject(job, windows.JobObjectExtendedLimitInformation, uintptr(unsafe.Pointer(&info)), uint32(unsafe.Sizeof(info)))
	if err != nil {
		release()
		return nil, err
	}
	handle, err := windows.OpenProcess(windows.PROCESS_SET_QUOTA|windows.PROCESS_TERMINATE, false, uint32(pid))
	if err != nil {
		release()
		return nil, err
	}
	defer windows.CloseHandle(handle)
	if err = windows.AssignProcessToJobObject(job, handle); err != nil {
		release()
		return nil, err
	}
	return release, nil
}

// A process-level request only. Do not alter the family's power plan, lid,
// screen timeout, explicit sleep or battery policy.
func pluggedIn(ctx context.Context) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	k := windows.NewLazySystemDLL("kernel32.dll")
	power := k.NewProc("GetSystemPowerStatus")
	execution := k.NewProc("SetThreadExecutionState")
	const continuous = 0x80000000
	defer execution.Call(continuous)
	timer := time.NewTicker(20 * time.Second)
	defer timer.Stop()
	for {
		var status struct {
			AC, Flag, Percent, Save byte
			Remaining, Full         uint32
		}
		ok, _, _ := power.Call(uintptr(unsafe.Pointer(&status)))
		flag := uintptr(continuous)
		if ok != 0 && status.AC == 1 {
			flag |= 1
		}
		execution.Call(flag)
		select {
		case <-ctx.Done():
			return
		case <-timer.C:
		}
	}
}

func (h handler) recoveryEvent(reason string) {
	// Only the last technical state is kept, with no service output, IP or code.
	log := filepath.Join(h.loc.data, "records", "last-restart.txt")
	if attr, err := os.Lstat(log); err == nil && !attr.Mode().IsRegular() {
		return
	}
	_ = os.WriteFile(log, []byte(fmt.Sprintf("%s %s\n", time.Now().Format(time.RFC3339), reason)), 0600)
}

func (h handler) Execute(_ []string, requests <-chan svc.ChangeRequest, updates chan<- svc.Status) (bool, uint32) {
	updates <- svc.Status{State: svc.StartPending, WaitHint: 15000}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go pluggedIn(ctx)
	w := watchdog{silence: 100 * time.Second, grace: 6500 * time.Millisecond, minDelay: 4 * time.Second,
		maxDelay: time.Minute, steady: 5 * time.Minute, event: h.recoveryEvent, contain: containChild,
		start: func() *exec.Cmd {
			cmd := node(h.loc.here, "serve", h.loc.data)
			cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: windows.CREATE_NO_WINDOW}
			return cmd
		}}
	done := make(chan struct{})
	go func() { w.run(ctx); close(done) }()
	running := svc.Status{State: svc.Running, Accepts: svc.AcceptStop | svc.AcceptShutdown}
	updates <- running
	for {
		select {
		case <-done:
			return true, 1
		case r, ok := <-requests:
			if !ok || r.Cmd == svc.Stop || r.Cmd == svc.Shutdown {
				updates <- svc.Status{State: svc.StopPending, WaitHint: 15000}
				cancel()
				<-done
				return false, 0
			}
			if r.Cmd == svc.Interrogate {
				updates <- running
			}
		}
	}
}
