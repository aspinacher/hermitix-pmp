//go:build !windows

package proc

import (
	"os"
	"os/exec"
	"strconv"
)

// 非 Windows：**没有 OS 级内存硬上限**。
//
// Unix 侧的资源边界靠 cgroup（systemd-run / docker --memory），
// 但那需要 root 或 systemd 权限，超出本工具的适用范围。
// 故这里只做「软护栏」：限并发（internal/gobuild）+ 堆上限（MAVEN_OPTS）+
// 超时回收（proc 两级收尾）。
//
// **诚实记录**：Unix 上 hutil 的子进程**没有**内存硬上限——
// 需要硬上限时请用 systemd-run --scope -p MemoryMax=… 包住命令。

// DefaultMemoryLimitMB 非 Windows 不施加 OS 级上限（0 = 不限制）。
const DefaultMemoryLimitMB = 0

// MemoryLimitMB 非 Windows 恒为 0（不限制）；环境变量给了正值才跟随。
func MemoryLimitMB() int {
	if v := os.Getenv("HERMITSIM_MEM_LIMIT_MB"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return 0
}

// memoryGuard 非 Windows 是空壳。
type memoryGuard struct{}

// applyMemoryLimit 非 Windows 不做任何事（返回 nil guard）。
func applyMemoryLimit(cmd *exec.Cmd) (*memoryGuard, error) { return nil, nil }

// PeakJobMB 非 Windows 恒 0（无 OS 级上限可查）。
func (g *memoryGuard) PeakJobMB() int { return 0 }

// Close 空实现。
func (g *memoryGuard) Close() {}

// jobKilledByLimit 非 Windows 恒 false（没有 OS 级上限可判）。
func jobKilledByLimit(exit int, stderrTail string) bool { return false }
