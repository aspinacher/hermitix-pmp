//go:build windows

package proc

import "syscall"

// signalOf 把「逻辑信号号」翻成 Windows 上 os.Process.Signal 能吃的值。
// Windows 只有 Terminate（= SIGKILL）与 Interrupt（不可靠），故这里统一映射：
//
//	15(SIGTERM) → SIGKILL 语义（TerminateProcess）
//
// 这与 Python 侧在 Windows 上"terminate/kill 都殊途同归"的行为一致。
func signalOf(sig int) syscall.Signal {
	switch sig {
	case 9: // SIGKILL
		return syscall.SIGKILL
	default:
		return syscall.SIGTERM
	}
}
