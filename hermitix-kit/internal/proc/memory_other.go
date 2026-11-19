//go:build !windows

package proc

import "os/exec"

// 非 Windows:没有 OS 级内存硬上限(cgroup 需要 root/systemd 权限,超出本工具范围)。
// 软护栏 = 限并发 + 堆上限(MAVEN_OPTS)+ 两级收尾。诚实记录,不假装有限制。

// DefaultMemoryLimitMB 非 Windows 不施加 OS 级上限(0 = 不限制)。
const DefaultMemoryLimitMB = 0

// MemoryLimitMB 非 Windows 恒为 0(不限制);环境变量给了正值才跟随。
func MemoryLimitMB() int { return envLimitMB() }

// memoryGuard 非 Windows 是空壳。
type memoryGuard struct{}

// applyMemoryLimit 非 Windows 不做任何事(返回 nil guard)。
func applyMemoryLimit(cmd *exec.Cmd) (*memoryGuard, error) { return nil, nil }

// Close 空实现。
func (g *memoryGuard) Close() {}
