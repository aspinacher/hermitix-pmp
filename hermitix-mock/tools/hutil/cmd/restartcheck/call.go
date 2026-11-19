package restartcheck

import (
	"bytes"
	"encoding/json"
	goerrors "errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"

	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/netlocal"
	"hermitix/hutil/internal/paths"
)

// outcome 一次调用的结果。
//
// **分类（kind）用于判据，不只看 HTTP 码**——这是本工具的核心：
// 判据要求"失败必须有明确错误码"，而 transport 类（连接重置/拒连/超时）
// 恰是"没有明确错误码"的那一类，必须单列出来才能判。
type outcome struct {
	ok     bool
	kind   string // ok:<值> / http<码>[/<error.type>] / transport:<异常类>
	detail string
	ms     int
}

// callOnce 调一次扩展方法 /rt.Tools/who。
func callOnce(n int) outcome {
	body := bytes.NewReader([]byte(`{"args":[]}`))
	req, err := http.NewRequest(http.MethodPost,
		fmt.Sprintf("http://127.0.0.1:%d/rt.Tools/who", stubPort), body)
	if err != nil {
		return outcome{false, "transport:" + errKind(err), err.Error(), 0}
	}
	req.Header.Set("Content-Type", "application/json")

	t0 := time.Now()
	resp, err := netlocal.Do(req, callTimeout)
	if err != nil {
		// 连接被重置/拒连/超时：都要单独归类，它们**不是**"明确错误码"。
		return outcome{false, "transport:" + errKind(err), truncate(err.Error(), 100), 0}
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(resp.Body)
	ms := int(time.Since(t0).Milliseconds())

	if resp.StatusCode != http.StatusOK {
		// 4xx/5xx 都算"有明确错误码"——但要把 error.type 也提出来，判据更有信息量。
		var parsed struct {
			Error struct {
				Type string `json:"type"`
			} `json:"error"`
		}
		ty := ""
		if json.Unmarshal(raw, &parsed) == nil && parsed.Error.Type != "" {
			ty = "/" + parsed.Error.Type
		}
		return outcome{false, fmt.Sprintf("http%d%s", resp.StatusCode, ty),
			truncate(string(raw), 80), ms}
	}

	var parsed struct {
		Result any `json:"result"`
	}
	v := "null"
	if json.Unmarshal(raw, &parsed) == nil {
		v = fmt.Sprintf("%v", parsed.Result)
	}
	return outcome{true, "ok:" + v, fmt.Sprintf("%dms", ms), ms}
}

// errKind 把传输层错误归成稳定的类名（判据只看前缀 transport:）。
//
// **优先按 Go 的错误链判（errors.As / errno），子串只作兜底**：
// Python 侧用 `type(e).__name__`（结构化），Go 侧对应物是 net.Error / os.SyscallError
// 与 errno。按 errno 判是跨平台稳定的那一层。
//
// 诚实记录一次自我更正（2026-11-11）：我起初断言"Windows 的拒连文本不含 refused 字样、
// 按子串判会误归 other"，并在测试里为此加了反向证据。**实测证伪**——本机
// `syscall.ECONNREFUSED.Error()` 返回的正是 "connection refused"，
// 纯子串也能判对。⇒ 那条"反向证据"其实证不了任何东西，已删除。
//
// 保留结构化判定的真实理由（不夸大成"子串会错"）：
//   - 错误文本是各平台/各版本 syscall 实现的**展示层**，不受语义保证；
//     errno 是契约层。依赖展示层等于赌它不变。
//   - `net.Error.Timeout()` 只有接口判得出，文本里的 "timeout" 会被
//     "i/o timeout" / "context deadline exceeded" 等多种写法分流。
func errKind(err error) string {
	if err == nil {
		return "nil"
	}
	// 超时：net.Error 接口是唯一可靠判法（文本写法多种）。
	var netErr net.Error
	if goerrors.As(err, &netErr) && netErr.Timeout() {
		return "timeout"
	}
	// 拒连/重置：按 errno 归一（Windows 的 WSAECONNREFUSED 等在此同一入口）。
	var scErr *os.SyscallError
	if goerrors.As(err, &scErr) {
		return syscallKind(scErr.Err)
	}
	var opErr *net.OpError
	if goerrors.As(err, &opErr) {
		if opErr.Err != nil {
			return syscallKind(opErr.Err)
		}
		return "dial"
	}
	if goerrors.Is(err, io.EOF) || goerrors.Is(err, io.ErrUnexpectedEOF) {
		return "eof"
	}
	// 兜底：仍看一眼文本，但明确它是降级路径。
	s := err.Error()
	switch {
	case strings.Contains(s, "connection reset"):
		return "reset"
	case strings.Contains(s, "refused"):
		return "refused"
	case strings.Contains(s, "EOF"):
		return "eof"
	}
	return "other"
}

// syscallKind 把 errno 翻成稳定类名。
func syscallKind(err error) string {
	if err == nil {
		return "nil"
	}
	if goerrors.Is(err, syscall.ECONNRESET) || goerrors.Is(err, syscall.ECONNABORTED) {
		return "reset"
	}
	if goerrors.Is(err, syscall.ECONNREFUSED) {
		return "refused"
	}
	if goerrors.Is(err, syscall.ETIMEDOUT) {
		return "timeout"
	}
	if goerrors.Is(err, syscall.EPIPE) {
		return "pipe"
	}
	if errno, ok := err.(syscall.Errno); ok {
		return "errno" + strconv.Itoa(int(errno))
	}
	return "other"
}

// buildJar 编译并打包扩展 jar（javac + jar，全走 JDK 自带工具）。
//
// 每次先删 src 再建：避免上一次的 .class 残留（增量 javac 可能不覆盖旧文件）。
func buildJar(srcDir, javaSrc, jarOut string) error {
	if err := os.RemoveAll(srcDir); err != nil {
		return err
	}
	rtDir := filepath.Join(srcDir, "rt")
	if err := os.MkdirAll(rtDir, 0o755); err != nil {
		return err
	}
	srcFile := filepath.Join(rtDir, "Tools.java")
	if err := os.WriteFile(srcFile, []byte(javaSrc), 0o644); err != nil {
		return err
	}

	javac := filepath.Join(javaHome(), "bin", "javac.exe")
	if runtimeIsNotWindows() {
		javac = filepath.Join(javaHome(), "bin", "javac")
	}
	if out, err := exec.Command(javac, "-d", srcDir, srcFile).CombinedOutput(); err != nil {
		return fmt.Errorf("javac 失败: %s", truncate(string(out), 300))
	}

	_ = os.Remove(jarOut)
	jarTool := filepath.Join(javaHome(), "bin", "jar.exe")
	if runtimeIsNotWindows() {
		jarTool = filepath.Join(javaHome(), "bin", "jar")
	}
	if out, err := exec.Command(jarTool, "cf", jarOut, "-C", srcDir, "rt").CombinedOutput(); err != nil {
		return fmt.Errorf("jar 失败: %s", truncate(string(out), 300))
	}
	return nil
}

func javaHome() string {
	if v := os.Getenv("HERMITIX_JAVA_HOME"); v != "" {
		return v // 显式环境变量最优先（既有约定保留）
	}
	return jdk.Home() // 最新 ~/.jdks 优先 -> JAVA_HOME 兜底
}

func runtimeIsNotWindows() bool { return os.PathSeparator != '\\' }

func truncate(s string, n int) string {
	s = strings.ReplaceAll(s, "\n", " ")
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}

var _ = paths.Root
var _ = netlocal.Get
