//go:build windows

package proc

import (
	"os"
	"os/exec"
	"syscall"
)

// SetOwnProcessGroup 前台服务用 CREATE_NEW_PROCESS_GROUP 起:
// Ctrl-C 不会连带打到别的东西上,而收尾时按 PID 逐个杀(Windows 无组信号)。
//
// 必须在 cmd.Start() 之前调:SysProcAttr 只在启动那一刻读一次,
// 启动了再改不会报错、只是静默不生效。
// 0x00000200 = CREATE_NEW_PROCESS_GROUP,用字面量:kit 依赖纪律不引入 x/sys。
func SetOwnProcessGroup(cmd *exec.Cmd) {
	const createNewProcessGroup = 0x00000200
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: createNewProcessGroup}
}

// killGroup:Windows 无进程组信号,只能对单个进程发。
// Windows 上启动时已用 CREATE_NEW_PROCESS_GROUP,语义由 TerminateProcess 承担。
func killGroup(pid, sig int) error {
	p, err := os.FindProcess(pid)
	if err != nil {
		return err
	}
	return p.Signal(signalOf(sig))
}
