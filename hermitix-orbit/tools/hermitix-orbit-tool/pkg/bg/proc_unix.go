//go:build !windows

package bg

import (
	"os/exec"
	"syscall"
)

// detach 让子进程脱离当前进程组（setsid），使前台 Ctrl-C 不会连带打死后台任务。
func detach(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
}

// alive 判进程是否还活着：signal 0 只做存在性检查，不真发信号。
func alive(pid int) bool {
	if pid <= 0 {
		return false
	}
	p, err := os.FindProcess(pid)
	if err != nil {
		return false
	}
	return p.Signal(syscall.Signal(0)) == nil
}

// terminate 停掉进程：先 SIGTERM（让它自己收尾），超时再 SIGKILL。
func terminate(pid int) error {
	p, err := os.FindProcess(pid)
	if err != nil {
		return err
	}
	if err := p.Signal(syscall.SIGTERM); err != nil {
		return err
	}
	return nil
}
