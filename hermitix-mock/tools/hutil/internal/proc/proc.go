// Package proc 进程收尾：先 terminate，超时再 kill，逐级收尾。
//
// 从 Python `tools/utils/process.py` 的 `stop_process` / `kill_process` 迁来。
// **为什么要两级**：`terminate()` 本身有效（实测单条 `java -jar` 约 0.01s 退出），
// 但本项目 ShutdownHook 链 `Starter.stop()` → `ScriptExecutor.shutdown()` 里
// `awaitTermination(timeoutMillis)` 最长等满 **30s** 才 `shutdownNow()`，
// 而死循环脚本占住的业务线程 **Java 无法强杀**（《平台公共/00》L-4）
// → 钩子可能被拖住近 30s。
// 旧 Python 写法 `wait(timeout=n)` 在这时抛 TimeoutExpired：调用点多在 finally 里
// （load_test 收尾、e2e_smoke 各 check），**finally 中抛异常会盖掉真正的结果**，
// 且进程没被杀、端口不释放。故这里兜住超时并升级强杀。
//
// Go 侧天然没有"finally 抛异常盖结果"这个问题（错误是返回值），但仍保留两级语义，
// 因为**超时必须升级强杀**这件事本身与语言无关。
package proc

import (
	"fmt"
	"os"
	"os/exec"
	"strings"
	"time"
)

// Stop 停止子进程：terminate → 等 grace → kill → 再等 10s。
//
// Args:
//
//	p:     子进程；nil 时直接返回 0（调用方不必各自判空）
//	grace: 优雅终止的等待秒数——**要小于钩子最坏耗时（30s）**，否则 Ctrl-C 要干等半天；
//	       默认 10s 是「多数情况即时退出、最坏也只需再等 10s」的折中
//	label: 日志前缀（如 "httpServer"），便于区分是哪个服务卡住
//
// Returns: 进程退出码（未能取得时返回 -1）
func Stop(p *exec.Cmd, grace time.Duration, label string) int {
	if p == nil || p.Process == nil {
		return 0
	}
	tag := ""
	if label != "" {
		tag = "[" + label + "] "
	}

	// **已退出就直接取码**：不等信号、不打印，避免给"正常结束"也刷两行收尾日志。
	if p.ProcessState != nil && p.ProcessState.Exited() {
		return p.ProcessState.ExitCode()
	}

	if err := signalTerm(p); err != nil {
		fmt.Fprintf(os.Stderr, "%s发送终止信号失败: %v\n", tag, err)
	}

	if done := waitExit(p, grace); done {
		return p.ProcessState.ExitCode()
	}
	fmt.Fprintf(os.Stderr, "%s%v 内未退出，强制结束\n", tag, grace)

	if err := signalKill(p); err != nil {
		fmt.Fprintf(os.Stderr, "%s强杀失败: %v\n", tag, err)
		return -1
	}
	if done := waitExit(p, 10*time.Second); !done {
		fmt.Fprintf(os.Stderr, "%s强杀后仍未退出（可能已成僵尸进程）\n", tag)
	}
	if p.ProcessState == nil {
		return -1
	}
	return p.ProcessState.ExitCode()
}

// KillAll 逐个 Stop 一组进程（e2e 收尾用）。
func KillAll(procs []*exec.Cmd, grace time.Duration) {
	for i, p := range procs {
		Stop(p, grace, fmt.Sprintf("proc-%d", i))
	}
}

func signalTerm(p *exec.Cmd) error {
	// Windows 没有 SIGTERM 语义，Terminate 走 TerminateProcess；
	// 类 Unix 上优先发组信号（挡板用 setsid 起的进程组，含 java 子进程）。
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

// waitExit 等进程退出，超时返回 false。**不把超时当错误抛出**——由调用方决定升级动作。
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

// RunCapture 跑一条命令并捕获输出（stdout+stderr 合并，UTF-8 宽松解码）。
// 给"查一下"类工具用（netstat、git status 等）。
func RunCapture(args []string, timeout time.Duration) (string, int) {
	ctx, cancel := contextWithTimeout(timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, args[0], args[1:]...)
	out, err := cmd.CombinedOutput()
	return string(out), exitCode(cmd, err)
}

// QuoteForLog 给命令行加引号，便于日志里看清参数边界。
func QuoteForLog(args []string) string {
	var b strings.Builder
	for i, a := range args {
		if i > 0 {
			b.WriteByte(' ')
		}
		if strings.ContainsAny(a, " \t\"") {
			b.WriteByte('"')
			b.WriteString(strings.ReplaceAll(a, `"`, `\"`))
			b.WriteByte('"')
			continue
		}
		b.WriteString(a)
	}
	return b.String()
}
