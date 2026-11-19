package proc

import (
	"fmt"
	"os"
	"os/exec"
)

// Guard 子进程树资源护栏的句柄（Windows = Job Object；其他平台空壳）。
//
// ## 为什么需要（2026-11-16 事故）
//
// hutil 起的构建/挡板进程原本**没有资源边界**：Go 编译器 OOM 自杀后，
// 异常退出会连带上层（DSH 的 Job runner）清理链二次崩溃，把宿主拖下水。
// 本护栏把「崩」圈在子进程树内部：给整棵树设内存上限，超限由系统终止
// （退出码非 0），宿主不受影响；hutil 意外退出时 KILL_ON_JOB_CLOSE
// 连树收走，不留孤儿编译进程占内存。
//
// ## 使用纪律（三条）
//
//  1. Attach 必须在 cmd.Start() **之后**（要拿已存在的进程句柄）；
//  2. Close 必须在子进程退出**之后**——KILL_ON_JOB_CLOSE 会在句柄关闭时
//     杀掉整棵还活着的树，提前 Close = 把还在跑的命令杀掉；
//  3. Attach 失败不算失败——限并发（internal/gobuild）与堆上限（MAVEN_OPTS）
//     是第一道墙，OS 级硬上限缺了只降级（打一条告警），不把命令搞挂。
//
// **环境实效（2026-11-17 探针实测）**：本进程若已处于 Job 层级（如 DSH 的
// Job runner 包住它的子进程），子 Job 的内存上限**不强制**（仅根 Job 生效）；
// KILL_ON_JOB_CLOSE 有效。故在 Job 层级内，护栏实效 = KILL_ON_JOB_CLOSE
// 孤儿清理 +（作为第一道墙的）限并发与堆上限；内存硬上限在裸终端全效。
//
// 需要脱离本进程存活的子进程（如 hutil run -b 的后台挡板）**不要 Attach**。
type Guard struct{ inner *memoryGuard }

// Attach 把已启动的子进程（连同它此后派生的整棵树）挂进资源护栏。
//
// label 仅用于告警前缀；返回 nil = 未生效（平台不支持/挂载失败），调用方照常运行。
func Attach(cmd *exec.Cmd, label string) *Guard {
	if cmd == nil || cmd.Process == nil {
		return nil
	}
	g, err := applyMemoryLimit(cmd)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[%s] 内存护栏未生效（不影响本次运行）: %v\n", label, err)
		return nil
	}
	if g == nil {
		return nil
	}
	return &Guard{inner: g}
}

// Close 释放护栏。**必须在子进程退出后调用**（KILL_ON_JOB_CLOSE 清残留树）。
func (g *Guard) Close() {
	if g == nil {
		return
	}
	g.inner.Close()
}

// PeakJobMB 该闸下整树的峰值提交内存（MB）；0 = 不可得（平台不支持/未生效）。
// 用途：验证内存上限是否真的被环境强制（嵌套 Job 下不强制，见类型注释）。
func (g *Guard) PeakJobMB() int {
	if g == nil {
		return 0
	}
	return g.inner.PeakJobMB()
}

// KilledByLimit 按退出码 + 输出尾部特征，**保守**判断是否「被内存上限终止」。
// 宁可漏报也不误报：只认明确的 OOM 特征（Go/通用分配失败、JVM OutOfMemoryError）。
func KilledByLimit(exit int, stderrTail string) bool {
	return jobKilledByLimit(exit, stderrTail)
}
