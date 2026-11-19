package proc

import (
	"context"
	"os"
	"os/exec"
	"runtime"
	"time"
)

// isWindows 是否 Windows。封装成函数而非直接 runtime.GOOS 比较：调用点多，
// 且测试里可能要 stub。
func isWindows() bool { return runtime.GOOS == "windows" }

// contextWithTimeout 带超时的 context（封装一层，便于未来统一加取消传播）。
func contextWithTimeout(d time.Duration) (context.Context, context.CancelFunc) {
	if d <= 0 {
		return context.WithCancel(context.Background())
	}
	return context.WithTimeout(context.Background(), d)
}

// exitCode 从 error 里取退出码；拿不到（被信号杀/超时）返回 -1。
func exitCode(cmd *exec.Cmd, err error) int {
	if cmd.ProcessState != nil {
		return cmd.ProcessState.ExitCode()
	}
	if err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			if code := ee.ExitCode(); code >= 0 {
				return code
			}
		}
		return -1
	}
	return 0
}

// HasTTY stdout 是否接终端（决定要不要给人类看的颜色/表格线）。
func HasTTY() bool {
	fi, err := os.Stdout.Stat()
	if err != nil {
		return false
	}
	return fi.Mode()&os.ModeCharDevice != 0
}
