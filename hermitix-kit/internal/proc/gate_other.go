//go:build !windows

package proc

import (
	"os"
	"syscall"
)

// tryLockExclusive 对闸文件加独占 flock(LOCK_EX|LOCK_NB:立即失败不排队)。
// 注:Linux/BSD 的 flock 锁整个文件(无字节区间概念),登记内容的读不受影响;
// 字节区间偏移(gateLockOffset)只有 Windows 的 LockFileEx 用得上。
func tryLockExclusive(f *os.File) (bool, error) {
	err := syscall.Flock(int(f.Fd()), syscall.LOCK_EX|syscall.LOCK_NB)
	if err == nil {
		return true, nil
	}
	if err == syscall.EWOULDBLOCK {
		return false, nil
	}
	return false, err
}

// unlockGate 解除闸(句柄关闭时 OS 也会自动释放;这里显式解,语义清晰)。
func unlockGate(f *os.File) {
	_ = syscall.Flock(int(f.Fd()), syscall.LOCK_UN)
}
