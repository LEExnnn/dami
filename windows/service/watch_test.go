package main

import (
	"bufio"
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestWorkerHelper(t *testing.T) {
	if os.Getenv("DAMI_TEST_CHILD") != "1" {
		t.Skip("subprocess helper")
		return
	}
	mode := os.Args[len(os.Args)-1]
	switch mode {
	case "exit":
		os.Exit(12)
	case "hang":
		time.Sleep(3 * time.Minute)
		os.Exit(2)
	case "healthy":
		go func() {
			for {
				fmt.Println("ALIVE")
				time.Sleep(20 * time.Millisecond)
			}
		}()
		if line, _ := bufio.NewReader(os.Stdin).ReadString('\n'); line == "Q\n" {
			_ = os.WriteFile(os.Getenv("DAMI_RESULT"), []byte("stopped"), 0600)
			os.Exit(0)
		}
		os.Exit(1)
	}
	os.Exit(2)
}

func testWorker(mode, result string) *exec.Cmd {
	cmd := exec.Command(os.Args[0], "-test.run=^TestWorkerHelper$", "--", mode)
	cmd.Env = append(os.Environ(), "DAMI_TEST_CHILD=1", "DAMI_RESULT="+result)
	return cmd
}
func delay() time.Duration {
	if runtime.GOOS == "windows" {
		return 10 * time.Second
	}
	return time.Second
}
func TestWatchdogRecoversWorkerAndStopsOnlyOnce(t *testing.T) {
	ctx, stop := context.WithTimeout(context.Background(), 10*delay())
	defer stop()
	got := filepath.Join(t.TempDir(), "ok")
	var calls, alive, exits atomic.Int32
	started := make(chan struct{}, 1)
	w := watchdog{minDelay: 10 * time.Millisecond, maxDelay: time.Second, steady: time.Minute, grace: delay() * 2, silence: delay() * 2,
		start: func() *exec.Cmd {
			if calls.Add(1) == 1 {
				return testWorker("exit", got)
			}
			return testWorker("healthy", got)
		},
		contain: func(pid int) (func(), error) {
			if alive.Add(1) != 1 {
				t.Error("overlapping workers")
			}
			if calls.Load() == 2 {
				started <- struct{}{}
			}
			return func() { alive.Add(-1) }, nil
		}, event: func(reason string) {
			if reason != "exit" {
				t.Errorf("unexpected event %s", reason)
			}
			exits.Add(1)
		},
	}
	done := make(chan struct{})
	go func() { w.run(ctx); close(done) }()
	select {
	case <-ctx.Done():
		t.Fatal("restart timeout")
	case <-started:
	}
	time.Sleep(100 * time.Millisecond)
	stop()
	<-done
	if b, e := os.ReadFile(got); e != nil || string(b) != "stopped" {
		t.Fatal("controlled stop failed", e)
	}
	if alive.Load() != 0 || calls.Load() != 2 || exits.Load() != 1 {
		t.Fatal("restart count mismatch")
	}
}
func TestFrozenWorkerIsReapedAndMissingBinaryIsReported(t *testing.T) {
	w := watchdog{silence: 200 * time.Millisecond, grace: 100 * time.Millisecond,
		start:   func() *exec.Cmd { return testWorker("hang", "") },
		contain: func(int) (func(), error) { return func() {}, nil },
	}
	if got := w.once(context.Background()); got != "timeout" {
		t.Fatal(got)
	}
	w.start = func() *exec.Cmd { return exec.Command(filepath.Join(t.TempDir(), "missing-dami-worker")) }
	if got := w.once(context.Background()); got != "start" {
		t.Fatal(got)
	}
}
func TestApprovalNeedsInteractiveResponse(t *testing.T) {
	if _, e := answer(strings.NewReader("")); e == nil {
		t.Fatal("closed stdin approved")
	}
	for _, s := range []string{"", "STOP", "Q"} {
		if got, e := answer(strings.NewReader(s + "\r\n")); got != s || e != nil {
			t.Fatal(s, e)
		}
	}
}
func TestStagedCodeMustMatchAndUnrelatedServicesAreRefused(t *testing.T) {
	base, root := t.TempDir(), t.TempDir()
	var b strings.Builder
	for _, p := range append(append([]string{}, codeFiles...), hostFile) {
		target := filepath.Join(base, p)
		if e := os.MkdirAll(filepath.Dir(target), 0755); e != nil {
			t.Fatal(e)
		}
		if e := os.WriteFile(target, []byte(p), 0644); e != nil {
			t.Fatal(e)
		}
		if p != hostFile {
			fmt.Fprintf(&b, "%s  %s\n", digest([]byte(p)), p)
		}
	}
	manifest := []byte(b.String())
	if e := os.WriteFile(filepath.Join(base, manifestFile), manifest, 0600); e != nil {
		t.Fatal(e)
	}
	files, e := readPayload(base, digest(manifest))
	if e != nil {
		t.Fatal(e)
	}
	dir, e := stage(base, root, files)
	if e != nil {
		t.Fatal(e)
	}
	again, e := stage(base, root, files)
	if e != nil || again != dir {
		t.Fatal("repair", e)
	}
	if !ownedExe(root, filepath.Join(dir, hostFile)) {
		t.Fatal("service path rejected")
	}
	for _, foreign := range []string{filepath.Join(base, hostFile), filepath.Join(root, hostFile), filepath.Join(dir, "runtime", "other.exe"), filepath.Join(root, "v-1234", hostFile)} {
		if ownedExe(root, foreign) {
			t.Fatal(foreign)
		}
	}
	if e = os.WriteFile(filepath.Join(base, "server", "app.mjs"), []byte("changed"), 0600); e != nil {
		t.Fatal(e)
	}
	if _, e = readPayload(base, digest(manifest)); e == nil {
		t.Fatal("changed source accepted")
	}
	if e = os.WriteFile(filepath.Join(dir, "server", "app.mjs"), []byte("changed"), 0600); e != nil {
		t.Fatal(e)
	}
	if _, e = stage(base, root, files); e == nil {
		t.Fatal("changed installation accepted")
	}
}
func TestTailLoginMustMatchAdapterAndStayInPrivateRanges(t *testing.T) {
	good := `{"BackendState":"Running","Self":{"Online":true,"TailscaleIPs":["fd7a::1","100.88.50.99"],"KeyExpiry":"2027-01-01T07:00:00Z"}}`
	ip, expires, err := identity([]byte(good))
	if err != nil || ip != "100.88.50.99" || expires == "" {
		t.Fatal(ip, expires, err)
	}
	for _, incorrect := range []string{"{}", strings.ReplaceAll(good, "true", "false"), strings.ReplaceAll(good, "Running", "NeedsLogin"), strings.ReplaceAll(good, ip, "1.2.3.4")} {
		if _, _, err = identity([]byte(incorrect)); err == nil {
			t.Fatal("invalid status accepted")
		}
	}
	n := routes{Home: []adapter{{"Wi-Fi", "192.168.42.24"}}, Away: []adapter{{"Tailscale", ip}}}
	if _, _, e := selectNetwork(n, ip, 1); e != nil {
		t.Fatal(e)
	}
	if _, _, e := selectNetwork(n, "100.64.0.4", 1); e == nil {
		t.Fatal("foreign identity")
	}
	for _, home := range []adapter{{"*", "192.168.42.24"}, {"Ethernet", "0.0.0.0"}, {"LAN", "100.80.0.1"}, {"Wi-Fi", "1.2.3.4"}} {
		n.Home = []adapter{home}
		if _, _, e := selectNetwork(n, ip, 1); e == nil {
			t.Fatal(home)
		}
	}
	if _, _, ok := planNetworks([]byte(`{"home":{"name":"Wi-Fi","ip":"10.0.0.5"},"away":{"name":"Tailscale","ip":"100.88.50.99"}}`)); !ok {
		t.Fatal("failed to read rollback plan")
	}
}

func TestWorkerSnapshotRejectsMissingPartialAndStoppedState(t *testing.T) {
	for _, bad := range []string{"", "{}", `{"id":"a","home":{"status":"OK"}}`, `{"id":"b","home":{"status":"OK"},"away":{"status":"STOP"}}`} {
		if _, ok := workerSnapshot([]byte(bad)); ok {
			t.Fatal("stale worker accepted", bad)
		}
	}
	if id, ok := workerSnapshot([]byte(`{"id":"c","home":{"status":"WAIT"},"away":{"status":"OK"}}`)); id != "c" || !ok {
		t.Fatal("worker may start while Wi-Fi is still unavailable")
	}
}
