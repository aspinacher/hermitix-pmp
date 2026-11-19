//go:build !windows

package proc

import (
	"os"
	"syscall"
)

// killGroup 给进程组发信号（类 Unix）。
// 用 setsid 起的进程组含 java 及其子进程，只杀 java 一个会漏子进程、端口不释放。
// pgid 取不到时退回对单进程发信号（由调用方把 err 显出来）。
func killGroup(pid, sig int) error {
	pgid, err := syscall.Getpgid(pid)
	if err != nil || pgid <= 0 {
		p, ferr := os.FindProcess(pid)
		if ferr != nil {
			return ferr
		}
		return p.Signal(syscall.Signal(sig))
	}
	return syscall.Kill(-pgid, syscall.Signal(sig))
}
