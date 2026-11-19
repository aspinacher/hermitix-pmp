//go:build windows

package proc

import (
	"fmt"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

// Windows **Job Object 内存上限**（L3 硬护栏）。
//
// ## 为什么需要
//
// 2026-11-16 实测事故：go test ./... 默认按全部核数并行编译，峰值可达数 GB；
// 机器余量不足时 **Go 编译器 OOM 自杀** ⇒ 子进程异常退出 ⇒ 上层（DSH 的 Job runner）
// 在清理进程树时二次崩溃，把宿主拖下水。
//
// 本文件让「崩」发生在子进程内部：给整棵进程树设一个 Job 内存上限，
// 超限由系统拒绝该分配（进程拿到分配失败/异常退出，退出码非 0），宿主不受影响。
//
// ## 要点
//
//  1. **KILL_ON_JOB_CLOSE**：本进程退出时整棵树被杀——杜绝「编译进程变孤儿继续吃内存」；
//  2. **JOBOBJECT_EXTENDED_LIMIT_INFORMATION.JobMemoryLimit**：整棵树合计提交内存上限；
//  3. **AssignProcessToJobObject**：子进程创建**之后**按 PID 打开句柄挂进 Job，
//     此后派生的孙进程经继承入 Job；Start 与挂载之间毫秒级窗口里先派生的孙进程
//     收不进来，这是「挂起式启动」之外的最简做法，接受该小竞态——
//     挂失败则放弃硬上限，不影响功能（宁可没上限，也不要把命令搞挂）；
//  4. os.Process 不暴露其 Windows 句柄（handle 是非导出字段），
//     故按 PID 用 syscall.OpenProcess 重开一个 PROCESS_SET_QUOTA|TERMINATE 句柄。
//
// ## 依赖
//
// **仅 stdlib syscall**——本项目 go.mod 零第三方依赖、离线可构建，
// 与包内 signal_windows.go 的做法一致；不引 golang.org/x/sys。

var (
	modkernel32                   = syscall.NewLazyDLL("kernel32.dll")
	procCreateJobObjectW          = modkernel32.NewProc("CreateJobObjectW")
	procQueryInformationJobObject = modkernel32.NewProc("QueryInformationJobObject")
	procSetInformationJobObject   = modkernel32.NewProc("SetInformationJobObject")
	procAssignProcessToJobObject  = modkernel32.NewProc("AssignProcessToJobObject")
)

// JobObjectExtendedLimitInformation（winnt.h 的 JOBOBJECTINFOCLASS 值 = 9）。
// **一律用 class 9 + 完整扩展结构**：class 1（BasicLimit）实测会报「命令长度不正确」，
// class 9 从未失手（Set/Query 都用它，2026-11-17 探针实测）。
const jobObjectExtendedLimitInformationClass = 9

const (
	jobObjectLimitKillOnJobClose = 0x00002000
	jobObjectLimitJobMemory      = 0x00000200
)

// OpenProcess 的访问权（winnt.h）：设配额（内存上限）+ 终止（KILL_ON_JOB_CLOSE 需要）。
const (
	processSetQuota  = 0x00000100
	processTerminate = 0x00000001
)

// 结构体布局照 winbase.h 抄；uintptr 字段在 64 位为 8 字节、32 位为 4 字节，
// 与系统结构体天然对齐一致。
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

// DefaultMemoryLimitMB 子进程树的默认内存上限（MB）。
//
// 默认 4096MB：足够 Go/Maven 编译（限并发后峰值通常 <1.5GB），
// 又远小于「拖死宿主」的量级；被测 JVM 的堆很大也只是「天花板」，
// 实际提交量超限才会被拦——那正是想要的失败方式（命令自己死，宿主无恙）。
const DefaultMemoryLimitMB = 4096

// MemoryLimitMB 返回本次要施加的内存上限（MB）；0 = 不限制。
// 环境变量 HERMITSIM_MEM_LIMIT_MB 可覆盖（负数/非法值 = 不限制）。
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

// memoryGuard 持有 Job Object 句柄；关闭时整棵树被杀（KILL_ON_JOB_CLOSE）。
type memoryGuard struct {
	job syscall.Handle
}

// applyMemoryLimit 把 cmd 挂进一个带内存上限的 Job Object。
//
// 返回的 guard 必须被调用方持有到子进程退出；guard 为 nil 表示未施加限制
// （创建/挂载失败——**都不应让命令失败**，限并发与堆上限仍在起作用）。
//
// **嵌套 Job 的诚实边界（2026-11-17 探针实测）**：本进程若已处于某个 Job 层级
// （如 DSH 的 Job runner 会包住它的子进程），子 Job 的 JobMemoryLimit **不强制**
// ——实测 PeakJob 冲到 1084MB 而上限 512MB、进程无恙（内存类限制只有根 Job 生效）；
// 但 KILL_ON_JOB_CLOSE **有效**（实测句柄关闭即整树杀）。故：
//   - 裸终端环境：内存硬上限全效；
//   - Job 层级内：内存硬上限形同虚设，实效护栏 = 限并发（internal/gobuild）+ 堆上限
//     （MAVEN_OPTS）+ 超时杀树 + KILL_ON_JOB_CLOSE 孤儿清理。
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
		return nil, fmt.Errorf("打开子进程句柄失败（PID %d）: %v", cmd.Process.Pid, err)
	}
	defer syscall.CloseHandle(handle)
	r1, _, callErr = procAssignProcessToJobObject.Call(uintptr(job), uintptr(handle))
	if r1 == 0 {
		_ = syscall.CloseHandle(job)
		return nil, fmt.Errorf("子进程挂 Job 失败: %v", callErr)
	}
	return &memoryGuard{job: job}, nil
}

// PeakJobMB 返回该 Job 整树的峰值提交内存（MB）；查询失败返回 0。
// 用途：验证内存上限是否真的被环境强制（嵌套 Job 下不强制，见 applyMemoryLimit 注释）。
func (g *memoryGuard) PeakJobMB() int {
	if g == nil || g.job == 0 {
		return 0
	}
	var q jobObjectExtendedLimitInformation
	r1, _, _ := procQueryInformationJobObject.Call(
		uintptr(g.job),
		jobObjectExtendedLimitInformationClass,
		uintptr(unsafe.Pointer(&q)),
		unsafe.Sizeof(q),
	)
	if r1 == 0 {
		return 0
	}
	return int(q.PeakJobMemoryUsed / 1024 / 1024)
}

// Close 释放 Job 句柄（KILL_ON_JOB_CLOSE ⇒ 进程树随之被杀）。
//
// **必须在子进程退出后调用**：否则会连正在跑的子进程一起杀。
func (g *memoryGuard) Close() {
	if g == nil || g.job == 0 {
		return
	}
	_ = syscall.CloseHandle(g.job)
	g.job = 0
}

// jobKilledByLimit 判断退出是不是「因内存上限被终止」。
//
// Windows 不给专门的退出码，这里按「退出码非 0 + 输出含 OOM 特征」联合判断，
// **保守判定**——宁可漏报也不误报。覆盖三类特征：
// Go/通用分配失败（out of memory / cannot allocate / not enough memory）、
// JVM（OutOfMemoryError）。
func jobKilledByLimit(exit int, stderrTail string) bool {
	if exit == 0 {
		return false
	}
	low := strings.ToLower(stderrTail)
	for _, kw := range []string{
		"out of memory",
		"cannot allocate",
		"not enough memory",
		"outofmemoryerror",
	} {
		if strings.Contains(low, kw) {
			return true
		}
	}
	return false
}
