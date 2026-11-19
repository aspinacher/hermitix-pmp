//go:build windows

package proc

import (
	"fmt"
	"os"
	"os/exec"
	"strconv"
	"syscall"
	"unsafe"
)

// Windows Job Object 资源护栏(L3 硬护栏),提炼自 hutil internal/proc/memory_windows.go。
// 仅 stdlib syscall——kit 依赖纪律不引入 golang.org/x/sys。

var (
	modkernel32                   = syscall.NewLazyDLL("kernel32.dll")
	procCreateJobObjectW          = modkernel32.NewProc("CreateJobObjectW")
	procQueryInformationJobObject = modkernel32.NewProc("QueryInformationJobObject")
	procSetInformationJobObject   = modkernel32.NewProc("SetInformationJobObject")
	procAssignProcessToJobObject  = modkernel32.NewProc("AssignProcessToJobObject")
)

// JobObjectExtendedLimitInformation(winnt.h 的 JOBOBJECTINFOCLASS 值 = 9)。
// 一律用 class 9 + 完整扩展结构:class 1(BasicLimit)实测会报「命令长度不正确」,
// class 9 从未失手(蓝本 2026-11-17 探针实测)。
const jobObjectExtendedLimitInformationClass = 9

const (
	jobObjectLimitKillOnJobClose = 0x00002000
	jobObjectLimitJobMemory      = 0x00000200
)

// OpenProcess 的访问权(winnt.h):设配额(内存上限)+ 终止(KILL_ON_JOB_CLOSE 需要)。
const (
	processSetQuota  = 0x00000100
	processTerminate = 0x00000001
)

// 结构体布局照 winbase.h 抄;uintptr 字段随平台字长,与系统结构体天然对齐一致。
type ioCounters struct {
	ReadOperationCount  uint64
	WriteOperationCount uint64
	OtherOperationCount uint64
	ReadTransferCount   uint64
	WriteTransferCount  uint64
	OtherTransferCount  uint64
}

type jobObjectBasicLimitInformation struct {
	PerProcessUserTimeLimit int64
	PerJobUserTimeLimit     int64
	LimitFlags              uint32
	MinimumWorkingSetSize   uintptr
	MaximumWorkingSetSize   uintptr
	ActiveProcessLimit      uint32
	Affinity                uintptr
	PriorityClass           uint32
	SchedulingClass         uint32
}

type jobObjectExtendedLimitInformation struct {
	BasicLimitInformation jobObjectBasicLimitInformation
	IoInfo                ioCounters
	ProcessMemoryLimit    uintptr
	JobMemoryLimit        uintptr
	PeakProcessMemoryUsed uintptr
	PeakJobMemoryUsed     uintptr
}

// DefaultMemoryLimitMB 子进程树的默认内存上限(MB)。
// 默认 4096MB:足够 Go/Maven 编译,又远小于「拖死宿主」的量级。
const DefaultMemoryLimitMB = 4096

// MemoryLimitMB 返回本次要施加的内存上限(MB);0 = 不限制。
// 环境变量 HERMITSIM_MEM_LIMIT_MB 可覆盖(负数/非法值 = 不限制;与 hutil 同名兼容)。
func MemoryLimitMB() int {
	if v := os.Getenv("HERMITSIM_MEM_LIMIT_MB"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			if n < 0 {
				return 0
			}
			return n
		}
	}
	return DefaultMemoryLimitMB
}

// memoryGuard 持有 Job Object 句柄;关闭时整棵树被杀(KILL_ON_JOB_CLOSE)。
type memoryGuard struct {
	job syscall.Handle
}

// applyMemoryLimit 把 cmd 挂进一个带内存上限的 Job Object。
// 返回 nil guard 表示未施加限制(创建/挂载失败——都不应让命令失败)。
func applyMemoryLimit(cmd *exec.Cmd) (*memoryGuard, error) {
	limitMB := MemoryLimitMB()
	if limitMB <= 0 || cmd == nil || cmd.Process == nil {
		return nil, nil
	}
	h, _, callErr := procCreateJobObjectW.Call(0, 0)
	if h == 0 {
		return nil, fmt.Errorf("创建 Job Object 失败: %v", callErr)
	}
	job := syscall.Handle(h)
	info := jobObjectExtendedLimitInformation{
		BasicLimitInformation: jobObjectBasicLimitInformation{
			LimitFlags: jobObjectLimitKillOnJobClose | jobObjectLimitJobMemory,
		},
		JobMemoryLimit: uintptr(limitMB) * 1024 * 1024,
	}
	r1, _, callErr := procSetInformationJobObject.Call(
		h,
		jobObjectExtendedLimitInformationClass,
		uintptr(unsafe.Pointer(&info)),
		unsafe.Sizeof(info),
	)
	if r1 == 0 {
		_ = syscall.CloseHandle(job)
		return nil, fmt.Errorf("设置 Job 内存上限失败: %v", callErr)
	}
	handle, err := syscall.OpenProcess(processSetQuota|processTerminate, false, uint32(cmd.Process.Pid))
	if err != nil {
		_ = syscall.CloseHandle(job)
		return nil, fmt.Errorf("打开子进程句柄失败(PID %d): %v", cmd.Process.Pid, err)
	}
	defer syscall.CloseHandle(handle)
	r1, _, callErr = procAssignProcessToJobObject.Call(uintptr(job), uintptr(handle))
	if r1 == 0 {
		_ = syscall.CloseHandle(job)
		return nil, fmt.Errorf("子进程挂 Job 失败: %v", callErr)
	}
	return &memoryGuard{job: job}, nil
}

// Close 释放 Job 句柄(KILL_ON_JOB_CLOSE ⇒ 进程树随之被杀)。
// 必须在子进程退出后调用:否则会连正在跑的子进程一起杀。
func (g *memoryGuard) Close() {
	if g == nil || g.job == 0 {
		return
	}
	_ = syscall.CloseHandle(g.job)
	g.job = 0
}
