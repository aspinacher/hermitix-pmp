// Package proc 子进程生命周期内核:两级收尾(terminate→kill)、进程组、
// Windows Job 资源护栏与重型命令并发闸。
//
// 提炼自 hermitix-mock tools/hutil internal/proc(2026-11-18 P2 Wave2,mock hutil→hx mock
// 迁移,蓝本只读参考):两级收尾的 grace 取值、Job Object 的 API 陷阱结论、
// LockFileEx 字节闸的偏移陷阱,全部沿用蓝本实测结论,不另行发明。
package proc

import (
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"time"
)

// Stop 停止子进程:terminate → 等 grace → kill → 再等 10s。
//
// 为什么必须两级:Java 侧 ShutdownHook 链(Starter.stop → ScriptExecutor.shutdown)
// 的 awaitTermination 最长等满 30s 才 shutdownNow,死循环脚本占住的业务线程
// Java 无法强杀 → 钩子可能被拖住近 30s。grace 取 10s:多数情况即时退出,
// 最坏也只需再等 10s(要小于钩子最坏 30s,否则 Ctrl-C 要干等半天)。
func Stop(p *exec.Cmd, grace time.Duration, label string) int {
	if p == nil || p.Process == nil {
		return 0
	}
	tag := ""
	if label != "" {
		tag = "[" + label + "] "
	}

	// 已退出就直接取码:不等信号、不打印,避免给「正常结束」也刷两行收尾日志。
	if p.ProcessState != nil && p.ProcessState.Exited() {
		return p.ProcessState.ExitCode()
	}

	if err := signalTerm(p); err != nil {
		fmt.Fprintf(os.Stderr, "%s发送终止信号失败: %v\n", tag, err)
	}

	if done := waitExit(p, grace); done {
		return p.ProcessState.ExitCode()
	}
	fmt.Fprintf(os.Stderr, "%s%v 内未退出,强制结束\n", tag, grace)

	if err := signalKill(p); err != nil {
		fmt.Fprintf(os.Stderr, "%s强杀失败: %v\n", tag, err)
		return -1
	}
	if done := waitExit(p, 10*time.Second); !done {
		fmt.Fprintf(os.Stderr, "%s强杀后仍未退出(可能已成僵尸进程)\n", tag)
	}
	if p.ProcessState == nil {
		return -1
	}
	return p.ProcessState.ExitCode()
}

func signalTerm(p *exec.Cmd) error {
	// Windows 没有 SIGTERM 语义,Terminate 走 TerminateProcess;
	// 类 Unix 上优先发组信号(setsid 起的进程组,含 java 子进程)。
	if isWindows() {
		return p.Process.Kill()
	}
	return killGroup(p.Process.Pid, 15) // 15 = SIGTERM
}

func signalKill(p *exec.Cmd) error {
	if isWindows() {
		return p.Process.Kill()
	}
	return killGroup(p.Process.Pid, 9) // 9 = SIGKILL
}

// waitExit 等进程退出,超时返回 false。不把超时当错误抛出——由调用方决定升级动作。
func waitExit(p *exec.Cmd, d time.Duration) bool {
	done := make(chan struct{})
	go func() {
		_, _ = p.Process.Wait()
		close(done)
	}()
	select {
	case <-done:
		return true
	case <-time.After(d):
		return false
	}
}

func isWindows() bool { return runtime.GOOS == "windows" }
