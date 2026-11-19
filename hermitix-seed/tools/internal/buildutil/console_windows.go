//go:build windows

package buildutil

import (
	"syscall"
	"unsafe"
)

// SetConsoleUtf8 把 Windows 控制台输出代码页设为 UTF-8（65001）。
//
// Go 的 os.Stdout 在 Windows 上走 WriteFile，只有当控制台 CP 是 UTF-8 时中文才
// 不会变乱码。只切输出侧即可：我们从子进程读回来的字节本来就是 UTF-8
// （Java 侧已用 -Dfile.encoding=UTF-8 强制）。
//
// 失败不影响功能，只是日志可能乱码，所以忽略错误。
func SetConsoleUtf8() {
	kernel32 := syscall.NewLazyDLL("kernel32.dll")
	proc := kernel32.NewProc("SetConsoleOutputCP")
	if proc.Find() != nil {
		return
	}
	_, _, _ = proc.Call(uintptr(65001))
	// 输入侧一并切，避免交互式命令回显乱码
	procIn := kernel32.NewProc("SetConsoleCP")
	if procIn.Find() == nil {
		_, _, _ = procIn.Call(uintptr(65001))
	}
	_ = unsafe.Pointer(nil)
}
