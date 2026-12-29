package main

import (
	"context"
	"errors"
	"fmt"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc"
	"net"
	"os"
	"path/filepath"
	"time"
)

func main() {
	_ = windows.SetConsoleOutputCP(65001)
	p, e := locate()
	if e != nil {
		os.Exit(2)
	}
	if len(os.Args) == 2 && os.Args[1] == "serve" {
		if !owns(p.program, p.exe, linkPattern) {
			os.Exit(3)
		}
		if svc.Run(product, bridgeService{p}) != nil {
			os.Exit(4)
		}
		return
	}
	if err := interactive(p); err != nil {
		fmt.Println("提示　" + safeMessage(err))
		time.Sleep(40 * time.Second)
	}
}
func interactive(p paths) error {
	token := windows.GetCurrentProcessToken()
	user, e := token.GetTokenUser()
	if e != nil {
		return e
	}
	sid := user.User.Sid.String()
	if len(os.Args) > 2 || len(os.Args) == 2 && os.Args[1] != sid {
		return errors.New("请使用同一位 Windows 管理员账户确认。")
	}
	if !token.IsElevated() {
		if len(os.Args) != 1 {
			return errors.New("请由电脑管理员确认。")
		}
		ptr := windows.StringToUTF16Ptr
		if e = windows.ShellExecute(0, ptr("runas"), ptr(p.exe), ptr(sid), ptr(filepath.Dir(p.exe)), windows.SW_SHOWNORMAL); e != nil {
			return errors.New("未获得 Windows 管理权限，未进行操作。")
		}
		return nil
	}
	fmt.Println("小芽日记 · 外出同步管理  " + version)
	fmt.Println("请在自动打开的本机网页操作。不要转发地址或家庭码。")
	fmt.Println("操作过程中请保持窗口打开。关闭管理页不影响已安装的开机服务。")
	l, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		return e
	}
	stop := make(chan struct{}, 1)
	panel := newPanel(l.Addr().String(), func() {
		select {
		case stop <- struct{}{}:
		default:
		}
	})
	panel.perform = func(ctx context.Context, cmd, role string, progress func(string)) (result, error) {
		return manage(ctx, p, cmd, role, progress)
	}
	panel.configure = p.configureCoach
	server := webServer(panel)
	go server.Serve(l)
	defer server.Close()
	go panel.work("inspect", "")
	link := "http://" + panel.host + panel.base
	if e := windows.ShellExecute(0, nil, windows.StringToUTF16Ptr(link), nil, nil, windows.SW_SHOWNORMAL); e != nil {
		fmt.Println("浏览器未打开。请在这台电脑上打开这个临时地址，不要转发。")
		fmt.Println(link)
	}
	ticker := time.NewTicker(2 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-stop:
			time.Sleep(time.Second)
			return nil
		case t := <-ticker.C:
			if panel.expired(t) {
				return nil
			}
		}
	}
}
