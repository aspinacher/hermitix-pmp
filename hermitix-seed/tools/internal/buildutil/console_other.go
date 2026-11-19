//go:build !windows

package buildutil

// SetConsoleUtf8 的非 Windows 空实现。
//
// 类 Unix 终端本来就是 UTF-8，无需切换；留空实现让调用方不必按平台条件编译。
func SetConsoleUtf8() {
}
