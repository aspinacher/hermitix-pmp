//go:build windows

package cmdutil

import (
	"os"
	"syscall"
)

// ForceUtf8 在 Windows 上把标准流切到 UTF-8(移植自 seed tools 蓝本)。
// Windows 控制台默认本地代码页(中文机器 GBK/936),不切换则中文日志乱码,
// 容易误判成工具坏了;必须在任何输出之前调用。
func ForceUtf8() {
	// 与 seed 蓝本保持一致的开关(兼容其会话约定,无害);
	// 真正起作用的是下面把控制台代码页切到 65001。
	_ = os.Setenv("GOOUTPUT_ASCII", "0")
	SetConsoleUtf8()
}

// SetConsoleUtf8 把 Windows 控制台输出/输入代码页设为 65001(UTF-8)。
// 失败不影响功能,只是日志可能乱码,所以忽略错误。
func SetConsoleUtf8() {
	kernel32 := syscall.NewLazyDLL("kernel32.dll")
	proc := kernel32.NewProc("SetConsoleOutputCP")
	if proc.Find() != nil {
		return
	}
	_, _, _ = proc.Call(uintptr(65001))
	// 输入侧一并切,避免交互式命令回显乱码
	procIn := kernel32.NewProc("SetConsoleCP")
	if procIn.Find() == nil {
		_, _, _ = procIn.Call(uintptr(65001))
	}
}
