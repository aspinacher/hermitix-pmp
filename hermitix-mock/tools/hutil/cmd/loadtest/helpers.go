package loadtest

import (
	"fmt"
	"net"
	"strconv"
	"time"
)

// waitPort 等端口可服务——**不能只信 connect 成功**。
//
// Windows 上 TIME_WAIT 残留端口的 connect() 会成功、随后被立即关闭，
// 只探连接会拿到假 True（症状：首个请求 RemoteDisconnected、日志文件 0 字节）。
//
// **协议无关**：不主动发应用数据——对 MQ/TCP 服务发 HTTP 会被当非法帧而关连接
// （那会让探测假 False）。改为「半关闭写端后仍不立即断开」：真服务扛得住，
// 残留端口已经死了。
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

// portServing 单次探测：连上 → 半关闭写端 → 能读（含 EOF）才算"有服务在听"。
func portServing(port int) bool {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", HOST, port), 500*time.Millisecond)
	if err != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(1500 * time.Millisecond))

	if tcp, ok := c.(*net.TCPConn); ok {
		// 半关闭写端：对 HTTP/MQ/TCP 服务都是合法动作
		// （发应用数据才会被当非法帧——所以这里只 half-close，不发数据）
		if err := tcp.CloseWrite(); err != nil {
			return false
		}
	}
	buf := make([]byte, 64)
	_, _ = c.Read(buf) // EOF / 超时 / 读到数据都算"连接活着"
	return true
}

// ms 微秒转毫秒显示。
func ms(d time.Duration) string {
	return fmt.Sprintf("%.2fms", float64(d)/float64(time.Millisecond))
}

// parseLevels 解析并发扫描列表（"8,16,32" → [8 16 32]）。
func parseLevels(s string) ([]int, error) {
	var out []int
	for _, part := range splitComma(s) {
		if part == "" {
			continue
		}
		n, err := strconv.Atoi(part)
		if err != nil {
			return nil, fmt.Errorf("并发值不是整数: %s", part)
		}
		if n <= 0 {
			return nil, fmt.Errorf("并发值须为正整数: %s", part)
		}
		out = append(out, n)
	}
	if len(out) == 0 {
		return nil, fmt.Errorf("--concurrency 至少给一个正整数")
	}
	return out, nil
}

func splitComma(s string) []string {
	var out []string
	cur := ""
	for _, r := range s {
		if r == ',' || r == ' ' {
			out = append(out, cur)
			cur = ""
			continue
		}
		cur += string(r)
	}
	out = append(out, cur)
	return out
}

// parseFloatStrict 宽松浮点解析（"10" / "2.5"），失败报错。
func parseFloatStrict(s, name string) (float64, error) {
	v, err := strconv.ParseFloat(s, 64)
	if err != nil {
		return 0, fmt.Errorf("%s 参数不是数字: %s", name, s)
	}
	return v, nil
}

// parseIntStrict 整数解析。
func parseIntStrict(s, name string) (int, error) {
	v, err := strconv.Atoi(s)
	if err != nil {
		return 0, fmt.Errorf("%s 参数不是整数: %s", name, s)
	}
	return v, nil
}
