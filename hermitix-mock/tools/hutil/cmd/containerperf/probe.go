package containerperf

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"time"
)

// waitPort 等端口**可服务**——不能只信 connect 成功。
//
// Windows 上 TIME_WAIT 残留端口 connect() 会成功、随后被立即关闭，只探连接会拿到
// 假 True（症状：首个请求 RemoteDisconnected、而服务日志 0 字节——服务根本没起）。
//
// **协议无关**：不主动发应用数据（发了 HTTP 给 MQ/TCP 服务会被当非法帧关连接）。
// 只探「连接建立后仍活着」：真服务扛得住半关闭，残留端口已经死了。
func waitPort(port int, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if portServing(port) {
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

func portServing(port int) bool {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, port), 500*time.Millisecond)
	if err != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(1500 * time.Millisecond))
	if tcp, ok := c.(*net.TCPConn); ok {
		if err := tcp.CloseWrite(); err != nil {
			return false
		}
	}
	buf := make([]byte, 64)
	_, _ = c.Read(buf)
	return true
}

// verifyDelay 发探测请求，确认容器内的全局延时**真的**生效了。
//
// 为什么需要：容器首档起来时要做 cp 脚本 + JVM 启动 + 首扫，若 overlay 没读进去
// （或预热打在了还没就绪的窗口），第一档会量到「延时 0」的数字——
// 那种数字混在表里极难事后发现。宁可多等 2 秒，也要先确认。
func verifyDelay(delayMs int, tries int) bool {
	for i := 0; i < tries; i++ {
		t0 := time.Now()
		body, err := httpOnce(activePath, 20*time.Second)
		if err != nil {
			time.Sleep(1 * time.Second)
			continue
		}
		_ = body
		ms := float64(time.Since(t0).Microseconds()) / 1000.0
		if delayMs <= 0 || ms >= float64(delayMs)*0.7 {
			return true
		}
		time.Sleep(1 * time.Second)
	}
	return false
}

// serverTotal 服务端的请求总数。
//
// 两条取数路径：
//  1. **先从宿主直连**：Java 的 metrics 实际绑 0.0.0.0，通；
//  2. 不通再 `docker exec` 进容器 curl：Go/Rust 只绑 127.0.0.1，宿主访问不到
//     （这本身就是一处三端不一致）。
//
// 再兜底：`/metrics` 读不到 series 时退回 `/status` 的 `reqCount`——那是进程级
// 单调累加、永不为空（实测：Go 容器压了 42 万次，series 却是空的）。
// serverTotal 服务端的请求总数。
//
// ## 优先用 /status 的 reqCount，不用 /metrics 的 series 求和
//
// 实测（2026-11-11）发现 /metrics 的 series **会滞后/不完整**：同一次读取里
// `group=\"\"` 两条有值、而 `group=\"groupA\"ping` 那条**没值**（该请求明明刚打过）。
// 拿这种不完整的 series 求和会得到偏小的数（实测 total=31989，而 /status 是 48 万+）。
//
// /status 的 reqCount 是**进程级单调累加、永不为空**，才是可靠的分母基准。
// /metrics 只在 /status 读不到时兜底（留给 Go/Rust 那种 metrics.bind 只绑
// 127.0.0.1 的场景——但那种情况 exec 也读得到）。
func serverTotal(timeout time.Duration) int {
	if n := statusCount(timeout); n > 0 {
		return n
	}
	return metricsTotal(timeout)
}

// metricsTotal /metrics 的 series 求和（serverTotal 的兜底路径）。
func metricsTotal(timeout time.Duration) int {
	text := fetchMetrics(timeout)
	total, found := 0, false
	for _, line := range strings.Split(text, "\n") {
		if !strings.HasPrefix(line, "hermitix_requests_total{") {
			continue
		}
		found = true
		// 末个字段才是数值——series 可能**没有数值**（实测见过 `} ` 后什么都不带），
		// 那种行不能当 0 计入，也不该让解析失败。
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		if v, err := strconv.ParseFloat(fields[len(fields)-1], 64); err == nil {
			total += int(v)
		}
	}
	if found {
		return total
	}
	return 0
}

// fetchMetrics 读 /metrics 文本。**exec 的 curl 超时要短**：
//
// 压测高负载下 `docker exec` 本身可能因容器 CPU 被占满而阻塞数十秒，
// 一次慢读会把整个测量段拖长、伪造出「服务端变慢」的假象。
func fetchMetrics(timeout time.Duration) string {
	if body, ok := httpGetTotal(metricsPort, "/metrics", timeout); ok {
		return body
	}
	rc, out := dockerRun("docker", "exec", container,
		"curl", "-s", "--max-time", "3",
		fmt.Sprintf("http://%s:%d/metrics", host, metricsPort))
	if rc != 0 {
		return ""
	}
	return out
}

// statusCount /status 的进程级请求计数（reqCount）。
func statusCount(timeout time.Duration) int {
	body, ok := httpGetTotal(metricsPort, "/status", timeout)
	if !ok {
		rc, out := dockerRun("docker", "exec", container,
			"curl", "-s", "--max-time", "3",
			fmt.Sprintf("http://%s:%d/status", host, metricsPort))
		if rc != 0 {
			return 0
		}
		body = out
	}
	var doc struct {
		ReqCount int `json:"reqCount"`
	}
	if err := json.Unmarshal([]byte(body), &doc); err != nil {
		return 0
	}
	return doc.ReqCount
}

// httpGetTotal 宿主的 HTTP GET（Content-Length 或读到 EOF），返回 (body, 成功?)。
func httpGetTotal(port int, path string, timeout time.Duration) (string, bool) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, port), timeout)
	if err != nil {
		return "", false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(timeout))

	req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", path, host)
	if _, err := c.Write([]byte(req)); err != nil {
		return "", false
	}
	// Connection: close ⇒ 服务端会关连接，读到 EOF 即完整
	var raw bytes.Buffer
	tmp := make([]byte, 8192)
	for {
		n, err := c.Read(tmp)
		if n > 0 {
			_, _ = raw.Write(tmp[:n])
		}
		if err != nil {
			if err == io.EOF {
				break
			}
			return "", false
		}
	}
	_, body := splitHTTP(raw.Bytes())
	if body == "" {
		return "", false
	}
	return body, true
}

// httpOnce 打一个真请求并读完响应（verifyDelay 用）。
func httpOnce(path string, timeout time.Duration) (string, error) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, httpPort), timeout)
	if err != nil {
		return "", err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(timeout))
	req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", path, host)
	if _, err := c.Write([]byte(req)); err != nil {
		return "", err
	}
	var raw bytes.Buffer
	tmp := make([]byte, 8192)
	for {
		n, err := c.Read(tmp)
		if n > 0 {
			_, _ = raw.Write(tmp[:n])
		}
		if err != nil {
			if err == io.EOF {
				break
			}
			return "", err
		}
	}
	_, body := splitHTTP(raw.Bytes())
	return body, nil
}

func splitHTTP(raw []byte) (string, string) {
	s := string(raw)
	if i := strings.Index(s, "\r\n\r\n"); i >= 0 {
		return s[:i], s[i+4:]
	}
	return s, ""
}

// serverRate 用服务端计数器独立量一段真实吞吐。
//
// 与 oneRound 的差别：这里不跑客户端负载，只隔 `seconds` 读两次计数做差
// ——用于确认「服务端自己认为它处理了多少」。
func serverRate(seconds float64, timeout time.Duration) float64 {
	before := serverTotal(timeout)
	time.Sleep(time.Duration(seconds * float64(time.Second)))
	after := serverTotal(timeout)
	if after <= 0 || seconds <= 0 {
		return 0
	}
	_ = before
	return float64(after) / seconds
}
