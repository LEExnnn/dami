package main

import (
	"context"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/svc/mgr"
)

// These tests do not register a service, change power options or access a
// household. The only process put into the test job is a disposable child.
func TestServiceConfigurationUsesOwnLowPrivilegeProcessAndQuotedPath(t *testing.T) {
	root := `C:\Program Files\SproutSampleSync`
	folder := filepath.Join(root, "v-0123456789abcdef0102")
	c := config(folder, mgr.StartAutomatic)
	parts, e := windows.DecomposeCommandLine(c.BinaryPathName)
	if e != nil || len(parts) != 2 || !ownedExe(root, parts[0]) || parts[1] != "serve" {
		t.Fatal(c.BinaryPathName, e)
	}
	if c.StartType != windows.SERVICE_AUTO_START || c.SidType != windows.SERVICE_SID_TYPE_UNRESTRICTED ||
		c.ServiceStartName != `NT AUTHORITY\LocalService` || c.Password != "" || c.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS {
		t.Fatal("wrong account or service type")
	}
	if c.DelayedAutoStart || len(c.Dependencies) > 0 {
		t.Fatal("a late Tailscale adapter must not block home sync")
	}
	t.Setenv("NODE_OPTIONS", "--unwanted")
	t.Setenv("NODE_EXTRA_CA_CERTS", "test.pem")
	received := node(folder, "serve", `C:\ProgramData\SproutSampleSync`)
	if !strings.EqualFold(received.Path, filepath.Join(folder, "runtime", "node.exe")) {
		t.Fatal(received.Path)
	}
	for _, v := range received.Env {
		if strings.HasPrefix(strings.ToUpper(v), "NODE_") {
			t.Fatal("unexpected node override")
		}
	}
}
func TestChildBelongsToWindowsJobAndStops(t *testing.T) {
	result := filepath.Join(t.TempDir(), "closed")
	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
	defer cancel()
	w := watchdog{grace: 15 * time.Second, silence: 35 * time.Second,
		start: func() *exec.Cmd { return testWorker("healthy", result) },
		contain: func(pid int) (func(), error) {
			free, e := containChild(pid)
			if e != nil {
				t.Errorf("job error %v", e)
				return nil, e
			}
			time.AfterFunc(600*time.Millisecond, cancel)
			return free, nil
		}}
	if status := w.once(ctx); status != "stop" {
		t.Fatal(status)
	}
	if s, err := os.ReadFile(result); err != nil || string(s) != "stopped" {
		t.Fatal(err)
	}
}
func TestProvisioningAccessDescriptorsParse(t *testing.T) {
	for _, rights := range []string{"0x1200a9", "0x1301bf"} {
		sd, err := windows.SecurityDescriptorFromString(directoryPolicy("S-1-5-80-1-2-3-4-5", rights))
		if err != nil {
			t.Fatal(err)
		}
		acl, _, err := sd.DACL()
		if err != nil || acl == nil {
			t.Fatal(err)
		}
		owner, _, err := sd.Owner()
		if err != nil || !owner.IsWellKnown(windows.WinBuiltinAdministratorsSid) {
			t.Fatal(err)
		}
	}
}
