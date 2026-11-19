//go:build !windows

package proc

import (
	"os"
	"os/exec"
	"syscall"
)

// SetOwnProcessGroup 类 Unix 上 setsid:子进程自成会话与进程组,
// Ctrl-C 只打到我们这一组、收尾时按 pgid 发组信号
// (能把 java 及它拉起的子进程一并带走——只杀 java 会漏子进程、端口不释放)。
func SetOwnProcessGroup(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
}

// killGroup 给进程组发信号(类 Unix)。
// pgid 取不到时退回对单进程发信号(由调用方把 err 显出来)。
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
