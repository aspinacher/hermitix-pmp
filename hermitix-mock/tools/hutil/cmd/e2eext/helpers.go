package e2eext

import (
	"encoding/json"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"

	"hermitix/hutil/internal/paths"
)

func fatJar() string { return paths.FatJarPath() }

func filepathBase(p string) string { return filepath.Base(p) }

func joinPids(pids []string) string { return strings.Join(pids, "、PID ") }

func contains(s, sub string) bool { return strings.Contains(s, sub) }

// stringsReader 字符串转 io.Reader（省得每个调用点都 import strings）。
func stringsReader(s string) *strings.Reader { return strings.NewReader(s) }

// javaBin 定位 java（与 restart-check 同顺序）。
func javaBin() string {
	cand := filepath.Join(jdkHome(), "bin", "java.exe")
	if runtime.GOOS != "windows" {
		cand = filepath.Join(jdkHome(), "bin", "java")
	}
	if fileExists(cand) {
		return cand
	}
	if p, err := exec.LookPath("java"); err == nil {
		return p
	}
	return "java"
}

// javaProc 造 java 进程命令（扩展开关经 env，不占命令行参数位）。
func javaProc() *exec.Cmd {
	// -D 必须在 -jar 之前（JVM 参数，不是应用参数）；写了 env 里等于没写
	// （restart-check 那里实测栽过）。端口也一并覆盖，本机 11000 常被占。
	return exec.Command(javaBin(),
		"-Dhermitix.httpServer.port="+strconvItoa(port),
		"-jar", fatJar(), "--mode=httpServer")
}

func strconvItoa(n int) string { return strconv.Itoa(n) }

// waitMyPort 等端口可连接，**同时确认本进程还活着**。
//
// 这是本工具与"只等端口通"的关键区别：上一次的残留进程还占着端口时，
// 只等端口会立刻对**旧进程**返回 True，随后所有断言都打在旧服务上
// （症状：代码全对却各种 404/空，极具误导）。
// 判据：本进程已退出 → 直接返回 False（端口被占就属这种）。
func waitMyPort(done <-chan struct{}, port int, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if processGone(done) {
			return false // 本进程已退出（端口被占就属这种）
		}
		if dialOK(port) {
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

// processGone 进程是否已退出。
//
// **不能靠 `p.Signal(0)`**：Windows 上 os.Process.Signal 对已退出进程也可能
// 返回 nil（句柄未关时），会误判"还活着"。可靠做法是等 Wait 返回——
// 这里用一个已关闭的 channel 表示"已退出"，由 startStub 起 goroutine 置位。
func processGone(done <-chan struct{}) bool {
	select {
	case <-done:
		return true
	default:
		return false
	}
}

// dialOK 端口能否连上（与 internal/ports 的 dial 口径一致：0.5s）。
func dialOK(port int) bool {
	conn, err := net.DialTimeout("tcp",
		fmt.Sprintf("127.0.0.1:%d", port), 500*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

// waitLog 等日志出现 marker。
func waitLog(marker string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if b, err := os.ReadFile(logPath()); err == nil {
			if strings.Contains(string(b), marker) {
				return true
			}
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

// parseMethods 从 /__api 响应里取方法名清单。
//
// 结构：{"services":[{"methods":[{"name":...},...]},...]}
// 取不到时返回 nil（调用方据此判 FAIL，别把"解析失败"蒙成"方法不对"）。
func parseMethods(body string) []string {
	var doc struct {
		Services []struct {
			Methods []struct {
				Name string `json:"name"`
			} `json:"methods"`
		} `json:"services"`
	}
	if err := json.Unmarshal([]byte(body), &doc); err != nil {
		return nil
	}
	var out []string
	for _, s := range doc.Services {
		for _, m := range s.Methods {
			out = append(out, m.Name)
		}
	}
	return out
}

// jsonResult 取 {"result": ...} 的字符串形式（用于 == "pong" 比对）。
func jsonResult(body string) string {
	var doc struct {
		Result *json.RawMessage `json:"result"`
	}
	if err := json.Unmarshal([]byte(body), &doc); err != nil || doc.Result == nil {
		return ""
	}
	var s string
	if json.Unmarshal(*doc.Result, &s) == nil {
		return s
	}
	return strings.TrimSpace(string(*doc.Result))
}

// jsonNumber 取 {"result": N} 的数值（用于 1520.40 比对）。
func jsonNumber(body string) float64 {
	var doc struct {
		Result *float64 `json:"result"`
	}
	if err := json.Unmarshal([]byte(body), &doc); err != nil || doc.Result == nil {
		return 0
	}
	return *doc.Result
}

// sameSet 两个字符串集合是否相同（顺序无关）。
func sameSet(got, want []string) bool {
	if len(got) != len(want) {
		return false
	}
	m := map[string]int{}
	for _, g := range got {
		m[g]++
	}
	for _, w := range want {
		m[w]--
		if m[w] < 0 {
			return false
		}
	}
	return true
}
