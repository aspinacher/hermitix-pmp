//go:build windows

package memguard

import (
	"fmt"
	"syscall"
	"unsafe"
)

// freeMemMB 用 GlobalMemoryStatusEx 读可用物理内存。
// 不引 golang.org/x/sys(依赖纪律:仅标准库+cobra),直接 syscall。
var kernel32 = syscall.NewLazyDLL("kernel32.dll")

var globalMemoryStatusEx = kernel32.NewProc("GlobalMemoryStatusEx")

type memoryStatusEx struct {
	length               uint32
	memoryLoad           uint32
	totalPhys            uint64
	availPhys            uint64
	totalPageFile        uint64
	availPageFile        uint64
	totalVirtual         uint64
	availVirtual         uint64
	availExtendedVirtual uint64
}

func freeMemMB() (uint64, error) {
	var ms memoryStatusEx
	ms.length = uint32(unsafe.Sizeof(ms))
	r1, _, lastErr := globalMemoryStatusEx.Call(uintptr(unsafe.Pointer(&ms)))
	if r1 == 0 {
		return 0, fmt.Errorf("GlobalMemoryStatusEx 失败:%v", lastErr)
	}
	return ms.availPhys / (1024 * 1024), nil
}
