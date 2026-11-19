package e2esmoke

import (
	"fmt"
	"os"
	"os/exec"
	"strings"
	"time"

	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/ports"
	"hermitix/hutil/internal/proc"
)

// runner 一个正在跑的挡板进程。
type runner struct {
	mode  string
	cmd   *exec.Cmd
	guard *proc.Guard // 资源护栏（Windows Job Object）；Close 必须在进程退出之后
}

// start 起真实进程；若目标端口已被别的进程占着，记为一项 FAIL 并返回 nil。
//
// 为什么必须在 start 里就拦：端口被占时旧进程仍在服务——waitPort 会**立刻**返回
// 真，随后的业务断言读到的全是旧进程的响应，于是测试"通过"，验的却不是本次 jar。
// 这类假阳性比启动失败更难查（Python 侧 2026-11-09 实测：一次端口残遗留住了
// metrics 断言 FAIL，根因是两个端口被两个进程分持）。
//
// 返回 nil 而不返回 error：调用方顺序跑各 check，一个模式起不来不该中断整个流程——
// 记一项 FAIL 才能继续跑完、报告仍完整。
//
// jvmArgs：给 java 的额外 -D 开关（如 fileServer 冒烟要把 hermitix.fileRoot 指到
// 临时目录，避开仓库根 files/——零污染）。变参向后兼容：六个既有调用方不动。
func start(mode string, port int, results *[]result, jvmArgs ...string) *runner {
	if port != 0 {
		if holders := ports.Holders(port); len(holders) > 0 {
			// 说清这是「监控端口」而不是该模式的业务端口：六模式共用 19999，
			// job/war 这类没有专属业务端口的模式预检的正是它——措辞含混会让人
			// 误以为 job 有端口要求，进而改错地方。
			kind := fmt.Sprintf("端口 %d", port)
			if port == metricsPort {
				kind = "监控端口 19999"
			}
			who := "PID " + strings.Join(holders, "、PID ")
			*results = append(*results, result{
				name: mode + " 启动",
				ok:   false,
				info: fmt.Sprintf("%s已被占用（%s）——先结束该进程，否则验的是旧进程的服务", kind, who),
			})
			return nil
		}
	}

	log, err := os.Create(logPath(mode))
	if err != nil {
		*results = append(*results, result{mode + " 启动", false, "建日志文件失败: " + err.Error()})
		return nil
	}

	args := []string{"-Dhermitix.log.mode=" + mode} // logback [MODE] 列
	args = append(args, jvmArgs...)
	args = append(args, "-jar", fatJar(), "--mode="+mode)
	cmd := exec.Command(javaBin(), args...)
	cmd.Dir = paths.Root // **运行期 CWD 必须是仓库根**（scripts/ 按 CWD 相对解析）
	cmd.Stdout = log
	cmd.Stderr = log
	cmd.Env = append(os.Environ(),
		"HERMITIX_MODE="+mode, // main() 前的早期日志也能带标识
		"PYTHONIOENCODING=utf-8",
	)

	if err := cmd.Start(); err != nil {
		_ = log.Close()
		*results = append(*results, result{mode + " 启动", false, "启动失败: " + err.Error()})
		return nil
	}
	// **资源护栏（L3）**：挡板进程树挂 Job（内存上限 + KILL_ON_JOB_CLOSE）——
	// 本进程若意外退出，整棵树被系统收走，不留占着端口的孤儿 java。
	return &runner{mode: mode, cmd: cmd, guard: proc.Attach(cmd, mode)}
}

// stop 停止真实进程。两级收尾（terminate → 超时再 kill）。
//
// 为什么必须两级：ShutdownHook 链 `Starter.stop()` → `ScriptExecutor.shutdown()` 里
// `awaitTermination` 最长等满 30s 才 `shutdownNow()`，而死循环脚本占住的业务线程
// **Java 无法强杀**（《平台公共/00》L-4）→ 钩子可能被拖住近 30s。
// 且本函数在 defer（= Go 的 finally）里被调——Python 侧正是在这里栽过：
// `finally` 中抛异常会盖掉真正的检查结果，且进程没杀、端口不释放。
// Go 侧错误是返回值，天然没这个问题，但两级语义要保留。
func (r *runner) stop() {
	if r == nil || r.cmd == nil {
		return
	}
	// grace 10s：多数情况即时退出，最坏也只需再等 10s（要小于钩子最坏 30s）。
	// 直接复用 internal/proc.Stop——它已含 Windows/Unix 的跨平台两级收尾，
	// 在此再造一套会让如何正确杀挡板进程分叉成两处。
	_ = proc.Stop(r.cmd, 10*time.Second, r.mode)
	r.guard.Close() // **在进程退出之后**——KILL_ON_JOB_CLOSE 会杀掉还活着的树
}

// waitPort 等端口可连接。
//
// 阈值**由调用方给**，不设全局默认：三个原调用方的阈值是按各自被测对象标定过的。
func waitPort(port int, timeout time.Duration) bool {
	return ports.WaitPort(port, timeout, "127.0.0.1", 200*time.Millisecond, 500*time.Millisecond)
}

// waitLog 等日志出现 marker = 服务**就绪**（而非仅端口监听）。
//
// 判据：日志含 marker（如「热加载已启动」= 首次扫描完成、路由已注册）。
func waitLog(mode, marker string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		b, err := os.ReadFile(logPath(mode))
		if err == nil && strings.Contains(string(b), marker) {
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

// readLog 读某模式的完整日志（断言 [MODE] 列等用）。
func readLog(mode string) string {
	b, err := os.ReadFile(logPath(mode))
	if err != nil {
		return ""
	}
	return string(b)
}

// detail 截断 info 供单行展示（日志内容可能很长）。
func detail(s string, n int) string {
	s = strings.ReplaceAll(s, "\n", " ")
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}
