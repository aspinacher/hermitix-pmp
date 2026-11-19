package proc

import (
	"fmt"
	"os"
	"os/exec"
)

// Guard 子进程树资源护栏的句柄(Windows = Job Object;其他平台空壳)。
//
// 提炼自 hutil internal/proc/guard(2026-11-16 实测事故的产物):
// 起的构建/挡板进程原本没有资源边界,子进程 OOM 自杀后异常退出会连带上层
// 清理链二次崩溃。本护栏把「崩」圈在子进程树内部:KILL_ON_JOB_CLOSE 保证
// 本进程意外退出时整棵树被系统收走,不留孤儿 java 占内存/占端口。
//
// 使用纪律(沿用蓝本三条):
//  1. Attach 必须在 cmd.Start() 之后(要拿已存在的进程句柄);
//  2. Close 必须在子进程退出之后——KILL_ON_JOB_CLOSE 会在句柄关闭时
//     杀掉整棵还活着的树,提前 Close = 把还在跑的命令杀掉;
//  3. Attach 失败不算失败——降级为打一条告警,不把命令搞挂。
//
// 环境实效(蓝本 2026-11-17 探针实测):本进程若已处于 Job 层级(如 DSH 的
// Job runner 包住它的子进程),子 Job 的内存上限不强制(仅根 Job 生效);
// KILL_ON_JOB_CLOSE 有效。故在 Job 层级内,护栏实效 = 孤儿清理。
//
// 需要脱离本进程存活的子进程(如 mock run -b 的后台挡板)不要 Attach。
type Guard struct{ inner *memoryGuard }

// Attach 把已启动的子进程(连同它此后派生的整棵树)挂进资源护栏。
// label 仅用于告警前缀;返回 nil = 未生效(平台不支持/挂载失败),调用方照常运行。
func Attach(cmd *exec.Cmd, label string) *Guard {
	if cmd == nil || cmd.Process == nil {
		return nil
	}
	g, err := applyMemoryLimit(cmd)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[%s] 内存护栏未生效(不影响本次运行): %v\n", label, err)
		return nil
	}
	if g == nil {
		return nil
	}
	return &Guard{inner: g}
}

// Close 释放护栏。必须在子进程退出后调用(KILL_ON_JOB_CLOSE 清残留树)。
func (g *Guard) Close() {
	if g == nil {
		return
	}
	g.inner.Close()
}
