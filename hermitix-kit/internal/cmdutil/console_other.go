//go:build !windows

package cmdutil

// 类 Unix 终端本来就是 UTF-8,无需处理;留空实现让调用方不必按平台条件编译。
func ForceUtf8() {}

func SetConsoleUtf8() {}
