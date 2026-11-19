package loadtest

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"hermitix/hutil/internal/gobuild"
)

// metricsTotal 读服务端 /metrics 的**请求总数**计数（所有接口 success+error 之和）。
//
// 这是比客户端计数更可信的判据——服务端真正处理掉了多少请求。
// 不可达返回 (0, false)。
func metricsTotal(port int) (int, bool) {
	body, err := fetchBody(port, "/metrics")
	if err != nil {
		return 0, false
	}
	total, found := 0, false
	for _, line := range strings.Split(body, "\n") {
		if strings.HasPrefix(line, "hermitix_requests_total{") {
			found = true
			// 形如：hermitix_requests_total{...} 1234
			fields := strings.Fields(line)
			if len(fields) >= 2 {
				if v, err := strconv.ParseFloat(fields[len(fields)-1], 64); err == nil {
					total += int(v)
				}
			}
		}
	}
	return total, found
}

// fetchBody 打一个本机 GET 并只返回响应体（/metrics 只需要文本）。
func fetchBody(port int, path string) (string, error) {
	c, err := netDial(port)
	if err != nil {
		return "", err
	}
	defer c.Close()
	req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", path, HOST)
	if _, err := c.Write([]byte(req)); err != nil {
		return "", err
	}
	// Connection: close ⇒ 服务端会关连接，读到 EOF 即完整（无需算 Content-Length）
	var buf []byte
	tmp := make([]byte, 8192)
	for {
		n, err := c.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
		}
		if err != nil {
			if err == io.EOF {
				break
			}
			return "", err
		}
	}
	head, body := splitHTTP(buf)
	_ = head
	return body, nil
}

// splitHTTP 切成 (head, body)；找不到分隔返回 (全文, "")。
func splitHTTP(raw []byte) (string, string) {
	s := string(raw)
	if i := strings.Index(s, "\r\n\r\n"); i >= 0 {
		return s[:i], s[i+4:]
	}
	return s, ""
}

// netDial 连一个本机端口（10s 超时）。
func netDial(port int) (net.Conn, error) {
	return net.DialTimeout("tcp", fmt.Sprintf("%s:%d", HOST, port), 10*time.Second)
}

// goResult loadclient 的输出（JSON 一行）。
type goResult struct {
	N        int     `json:"n"`
	Errors   int     `json:"errors"`
	S2xx     int     `json:"s2xx"`
	S4xx     int     `json:"s4xx"`
	S5xx     int     `json:"s5xx"`
	TPS      float64 `json:"tps"`
	P50us    int64   `json:"p50_us"`
	P90us    int64   `json:"p90_us"`
	P99us    int64   `json:"p99_us"`
	Minus    int64   `json:"min_us"`
	Maxus    int64   `json:"max_us"`
	Avgus    int64   `json:"avg_us"`
	ElapsedS float64 `json:"elapsed_s"`
}

// measureGo 用 Go 客户端跑一个阶段。
//
// `processes>1` ⇒ 起 N 个 loadclient、并发摊开、结果求和。
//
// ⚠ **必须串行 spawn，不要并行**：Python 版用 ThreadPoolExecutor 并行起 N 个
// loadclient 时，客户端侧爆出数十万"传输错误"（错误与负载量无关、只与"并行"
// 有关——是 Python 线程 + subprocess 的句柄竞争）。Go 侧逐个子进程跑，
// 天然串行，没这个坑。
//
// ⚠ **合并出的 tps 求和不是速率**（N 段串行 ⇒ 总墙钟 = N × 段长，虚高 N 倍）。
// 真实速率用 `n / (len × elapsed)`，或直接看服务端 /metrics 计数差。
func measureGo(exe, url string, concurrency int, seconds, warmup float64, processes int) (goResult, error) {
	if processes <= 1 {
		return measureGoOne(exe, url, concurrency, seconds, warmup)
	}
	per := concurrency / processes
	counts := make([]int, processes)
	for i := range counts {
		counts[i] = per
	}
	for i := 0; i < concurrency-per*processes; i++ {
		counts[i]++
	}
	var merged goResult
	for _, c := range counts {
		if c <= 0 {
			continue
		}
		r, err := measureGoOne(exe, url, c, seconds, warmup)
		if err != nil {
			return merged, err
		}
		merged.N += r.N
		merged.Errors += r.Errors
		merged.S2xx += r.S2xx
		merged.S4xx += r.S4xx
		merged.S5xx += r.S5xx
		merged.TPS += r.TPS
		merged.P50us = max64(merged.P50us, r.P50us)
		merged.P90us = max64(merged.P90us, r.P90us)
		merged.P99us = max64(merged.P99us, r.P99us)
		merged.Minus = max64(merged.Minus, r.Minus)
		merged.Maxus = max64(merged.Maxus, r.Maxus)
		merged.Avgus = max64(merged.Avgus, r.Avgus)
		merged.ElapsedS = maxFloat(merged.ElapsedS, r.ElapsedS)
	}
	return merged, nil
}

func measureGoOne(exe, url string, concurrency int, seconds, warmup float64) (goResult, error) {
	var zero goResult
	out, err := exec.Command(exe,
		"-url", url,
		"-c", strconv.Itoa(concurrency),
		"-d", strconv.FormatFloat(seconds, 'g', -1, 64),
		"-w", strconv.FormatFloat(warmup, 'g', -1, 64),
	).Output()
	if err != nil {
		return zero, fmt.Errorf("loadclient 失败: %v\n%s", err, tail(string(out), 800))
	}
	lines := strings.Split(strings.TrimSpace(string(out)), "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		if strings.HasPrefix(strings.TrimSpace(lines[i]), "{") {
			var r goResult
			if err := json.Unmarshal([]byte(lines[i]), &r); err != nil {
				return zero, fmt.Errorf("解析 loadclient 输出失败: %v", err)
			}
			return r, nil
		}
	}
	return zero, fmt.Errorf("loadclient 输出里没有 JSON 行")
}

// buildLoadclient 构建 tools/loadclient（纯 Go、零依赖）到 .tmp。
func buildLoadclient(loadclientDir string) (string, error) {
	out := filepath.Join(".tmp", "loadclient.exe")
	if err := os.MkdirAll(".tmp", 0o755); err != nil {
		return "", err
	}
	// **内存护栏**：限编译并行度（见 internal/gobuild 的说明）
	bcmd := exec.Command("go", gobuild.GoBuildArgs("-o", out, ".")...)
	bcmd.Env = gobuild.Env()
	b, err := bcmd.CombinedOutput()
	if err != nil {
		// 上游 stderr 对定位构建失败很关键，别吞
		return "", fmt.Errorf("构建 loadclient 失败: %s", tail(string(b), 800))
	}
	return out, nil
}

func max64(a, b int64) int64 {
	if b > a {
		return b
	}
	return a
}

func maxFloat(a, b float64) float64 {
	if b > a {
		return b
	}
	return a
}

func tail(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[len(s)-n:]
}
