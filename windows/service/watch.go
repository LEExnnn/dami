package main

import (
	"bufio"
	"context"
	"errors"
	"io"
	"os/exec"
	"strings"
	"time"
)

// There is exactly one worker. Controlled stops never enter the restart loop.
// The pipe also gives the worker a second way to notice a disappearing parent.
type watchdog struct {
	silence, grace, minDelay, maxDelay, steady time.Duration
	start                                      func() *exec.Cmd
	contain                                    func(int) (func(), error)
	event                                      func(string)
}

func (w watchdog) run(ctx context.Context) {
	delay := w.minDelay
	for ctx.Err() == nil {
		began := time.Now()
		reason := w.once(ctx)
		if ctx.Err() != nil {
			return
		}
		w.event(reason)
		if time.Since(began) >= w.steady {
			delay = w.minDelay
		}
		timer := time.NewTimer(delay)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
		if delay < w.maxDelay {
			delay = min(delay*2, w.maxDelay)
		}
	}
}

type heartbeat struct{ out chan struct{} }

func (h heartbeat) Write(b []byte) (int, error) {
	if strings.Contains(string(b), "ALIVE") {
		select {
		case h.out <- struct{}{}:
		default:
		}
	}
	return len(b), nil
}
func (w watchdog) once(ctx context.Context) string {
	cmd := w.start()
	tick := make(chan struct{}, 1)
	cmd.Stdout = heartbeat{tick}
	cmd.Stderr = io.Discard
	cmd.WaitDelay = w.grace
	in, err := cmd.StdinPipe()
	if err != nil {
		return "pipe"
	}
	defer in.Close()
	if ctx.Err() != nil {
		return "stopping"
	}
	if err = cmd.Start(); err != nil {
		return "start"
	}
	release, err := w.contain(cmd.Process.Pid)
	if err != nil {
		_ = cmd.Process.Kill()
		_ = cmd.Wait()
		return "contain"
	}
	defer release()
	done := make(chan struct{})
	go func() { _ = cmd.Wait(); close(done) }()
	deadline := time.NewTimer(w.silence)
	defer deadline.Stop()
	reason := "stop"
loop:
	for {
		select {
		case <-ctx.Done():
			break loop
		case <-done:
			return "exit"
		case <-tick:
			if !deadline.Stop() {
				select {
				case <-deadline.C:
				default:
				}
			}
			deadline.Reset(w.silence)
		case <-deadline.C:
			reason = "timeout"
			break loop
		}
	}
	_, _ = io.WriteString(in, "Q\n")
	_ = in.Close()
	select {
	case <-done:
	case <-time.After(w.grace):
		_ = cmd.Process.Kill()
		<-done
	}
	return reason
}

// Confirmation is explicit. A detached process or a closed console cannot
// accidentally approve installation or removal.
func answer(r io.Reader) (string, error) {
	value, e := bufio.NewReader(r).ReadString('\n')
	if e != nil {
		return "", errors.New("无法读取选择，请直接双击管理文件")
	}
	return strings.TrimSpace(value), nil
}
