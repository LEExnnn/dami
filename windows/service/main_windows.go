package main

import (
	"errors"
	"fmt"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

var openedAdmin = errors.New("admin window opened")

func run() error {
	if len(os.Args) < 2 || len(os.Args) > 3 {
		return errors.New("请双击文件夹里的编号文件")
	}
	action := os.Args[1]
	allowed := map[string]bool{"install": true, "backup": true, "rotate": true, "restore": true, "remove": true, "show": true, "restart": true}
	if !allowed[action] {
		return errors.New("请使用完整的管理文件")
	}
	l, err := locate(true)
	if err != nil {
		return err
	}
	if len(os.Args) == 2 && (action == "backup" || action == "rotate" || action == "restore") &&
		!exists(l.marker()) && !exists(filepath.Join(l.local, "moved-to-service.txt")) {
		if _, e := readPayload(l.here, payloadDigest); e != nil {
			return e
		}
		cmd := exec.Command(filepath.Join(l.here, "runtime", "node.exe"), "--no-warnings", filepath.Join(l.here, "windows", "home.mjs"), action)
		cmd.Dir = l.here
		cmd.Env = cleanEnv()
		cmd.Stdin = os.Stdin
		cmd.Stdout = os.Stdout
		cmd.Stderr = os.Stderr
		return cmd.Run()
	}
	token := windows.GetCurrentProcessToken()
	user, e := token.GetTokenUser()
	if e != nil {
		return e
	}
	sid := user.User.Sid.String()
	if len(os.Args) == 3 && sid != os.Args[2] {
		return errors.New("Windows 账户发生变化。请登录原来用于家庭同步的管理员账户，避免读到别人的记录")
	}
	if !token.IsElevated() {
		if len(os.Args) != 2 {
			return errors.New("请用自己的管理员账户确认安装")
		}
		here, e := os.Executable()
		if e != nil {
			return e
		}
		u := windows.StringToUTF16Ptr
		if e = windows.ShellExecute(0, u("runas"), u(here), u(action+" "+sid), u(l.here), windows.SW_SHOWNORMAL); e != nil {
			return errors.New("Windows 未授予管理权限。请由家长确认，程序未安装或更改")
		}
		return openedAdmin
	}
	return l.handle(action)
}
func main() {
	if len(os.Args) == 2 && os.Args[1] == "serve" {
		l, err := locate(false)
		if err != nil || !ownedExe(l.program, filepath.Join(l.here, hostFile)) {
			os.Exit(2)
		}
		if err = svc.Run(serviceName, handler{l}); err != nil {
			os.Exit(3)
		}
		return
	}
	_ = windows.SetConsoleCP(65001)
	_ = windows.SetConsoleOutputCP(65001)
	err := run()
	if errors.Is(err, openedAdmin) {
		return
	}
	if err != nil {
		fmt.Println("\n提示　" + strings.TrimSpace(err.Error()))
	}

	fmt.Print("\n按回车关闭此窗口  ")
	_, _ = answer(os.Stdin)
	if err != nil {
		os.Exit(1)
	}
}
