//go:build !windows

package run

import (
	"os/exec"
	"syscall"
)

// setOwnProcessGroup 类 Unix 上 setsid：子进程自成会话与进程组，
// Ctrl-C 只打到我们这一组、收尾时 internal/proc 按 pgid 发组信号
// （能把 java 及它拉起的子进程一并带走——只杀 java 会漏子进程、端口不释放）。
func setOwnProcessGroup(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
}
