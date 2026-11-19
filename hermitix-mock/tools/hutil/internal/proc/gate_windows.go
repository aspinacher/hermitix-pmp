//go:build windows

package proc

import (
	"os"
	"syscall"
	"unsafe"
)

// LockFileEx 的标志（winbase.h）：立即失败（不排队）+ 独占。
const (
	lockfileFailImmediately = 0x00000001
	lockfileExclusiveLock   = 0x00000002
)

// ERROR_LOCK_VIOLATION（winerror.h 33）：字节区间已被别人锁住。
const errnoLockViolation = syscall.Errno(33)

var (
	procLockFileEx   = modkernel32.NewProc("LockFileEx")
	procUnlockFileEx = modkernel32.NewProc("UnlockFileEx")
)

// tryLockExclusive 对闸文件加**独占字节锁**（只锁 gateLockOffset 处的 1 个字节）。
//
// **API 陷阱（实测踩过）**：LockFileEx 的加锁区间由 lpOverlapped 的
// Offset/OffsetHigh 指定，**不是**参数位上的 nNumberOfBytesToLockLow/High
// （那两个只是「区间长度」的低位/高位字）。曾把 1MB 偏移错传进长度高位字，
// 实际锁了 [0, 4TB)——整个文件连读都被拒，症状极像「锁区间与内容重叠」。
// 故锁标记必须经 Overlapped.Offset 传，且远离 0 号偏移的登记内容
// （Windows 字节锁连「读」都挡，实测 os.ReadFile 撞锁区间直接被拒）。
// 返回 false = 已被别人持有（ERROR_LOCK_VIOLATION），这不是错误。
func tryLockExclusive(f *os.File) (bool, error) {
	ol := syscall.Overlapped{Offset: uint32(gateLockOffset)}
	r1, _, callErr := procLockFileEx.Call(
		f.Fd(),
		lockfileFailImmediately|lockfileExclusiveLock,
		0,
		1, 0, // 区间长度 1 字节（低/高位字）
		uintptr(unsafe.Pointer(&ol)),
	)
	if r1 != 0 {
		return true, nil
	}
	if errno, ok := callErr.(syscall.Errno); ok && errno == errnoLockViolation {
		return false, nil
	}
	return false, callErr
}

// unlockGate 解除闸（句柄关闭时 OS 也会自动释放；这里显式解，语义清晰）。
func unlockGate(f *os.File) {
	ol := syscall.Overlapped{Offset: uint32(gateLockOffset)}
	_, _, _ = procUnlockFileEx.Call(f.Fd(), 0, 1, 0, uintptr(unsafe.Pointer(&ol)))
}
