//go:build windows

package run

import (
	"os/exec"
	"syscall"
)

// setOwnProcessGroup 前台服务用 CREATE_NEW_PROCESS_GROUP 起：
// Ctrl-C 不会连带打到别的东西上，而收尾时按 PID 逐个杀（Windows 无组信号）。
//
// **必须在 cmd.Start() 之前调**：SysProcAttr 只在启动那一刻读一次，
// 启动了再改不会报错、只是静默不生效——正是这个函数要避免的形态。
func setOwnProcessGroup(cmd *exec.Cmd) {
	cmd.SysProcAttr = winAttr()
}

// winAttr Windows 上给子进程开新进程组。
//
// 0x00000200 = CREATE_NEW_PROCESS_GROUP。用字面量而非常量名：对应定义在
// x/sys/windows 包里，本仓库**刻意不引入 x/sys**（离线环境只缓存了 go.mod
// 已有依赖，见工具链 Go 化方案 §0.3）。
func winAttr() *syscall.SysProcAttr {
	const createNewProcessGroup = 0x00000200
	return &syscall.SysProcAttr{CreationFlags: createNewProcessGroup}
}
