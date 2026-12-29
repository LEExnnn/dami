//go:build !windows

package main

import "os/exec"

// Non-Windows builds exercise the forwarding and synchronization code only.
func executableEnv(cmd *exec.Cmd) {}
func main()                       {}
