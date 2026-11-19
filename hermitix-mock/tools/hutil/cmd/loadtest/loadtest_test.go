package loadtest

import (
	"bytes"
	"net"
	"strings"
	"testing"
	"time"
)

// TestParseLevels 并发扫描列表解析。
func TestParseLevels(t *testing.T) {
	got, err := parseLevels("8,16,32,64")
	if err != nil {
		t.Fatal(err)
	}
	if len(got) != 4 || got[0] != 8 || got[3] != 64 {
		t.Fatalf("解析不对: %v", got)
	}
	// 单个值
	if got, _ := parseLevels("32"); len(got) != 1 || got[0] != 32 {
		t.Fatalf("单值解析不对: %v", got)
	}
	// 坏输入必须报错（不能把 "abc" 当 0 放过）。
	// "8,,16" 这类空段是**故意过滤**的（与 Python 的 if x.strip() 同口径）——
	// 扫描列表用逗号分隔，人写出来常有空段，报错只会添堵。
	for _, bad := range []string{"", "abc", "0", "-1"} {
		if _, err := parseLevels(bad); err == nil {
			t.Errorf("parseLevels(%q) 应报错", bad)
		}
	}
}

// TestPercentile 分位必须与 Python 版的线性插值同口径。
func TestPercentile(t *testing.T) {
	// 10 个点：1..10
	vals := make([]time.Duration, 10)
	for i := range vals {
		vals[i] = time.Duration(i+1) * time.Millisecond
	}
	// p50：k=(10-1)*0.5=4.5 → vals[4] + (vals[5]-vals[4])*0.5 = 5.5ms
	if got := percentile(vals, 0.50); got != 5500*time.Microsecond {
		t.Errorf("p50 = %v，期望 5.5ms", got)
	}
	if got := percentile(vals, 0.90); got != 9100*time.Microsecond {
		t.Errorf("p90 = %v，期望 9.1ms", got)
	}
	if got := percentile(vals, 0); got != time.Millisecond {
		t.Errorf("p0 = %v，期望 1ms", got)
	}
	if got := percentile(vals, 1); got != 10*time.Millisecond {
		t.Errorf("p100 = %v，期望 10ms", got)
	}
	// 空切片不得 panic
	if got := percentile(nil, 0.5); got != 0 {
		t.Errorf("空切片应返回 0，得到 %v", got)
	}
	// 单元素：任意分位都该是它
	one := []time.Duration{7 * time.Millisecond}
	if got := percentile(one, 0.99); got != 7*time.Millisecond {
		t.Errorf("单元素 p99 = %v，期望 7ms", got)
	}
}

// TestSplitHTTP 按 \r\n\r\n 切头/体；找不到分隔要给 (全文, "")。
func TestSplitHTTP(t *testing.T) {
	raw := "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"
	head, body := splitHTTP([]byte(raw))
	if !strings.Contains(head, "Content-Length") {
		t.Errorf("head 不对: %q", head)
	}
	if body != "hello" {
		t.Errorf("body 应为 hello，得到 %q", body)
	}
	// 无分隔：body 空
	head2, body2 := splitHTTP([]byte("garbage"))
	if body2 != "" || head2 != "garbage" {
		t.Errorf("无分隔时应为 (全文, \"\")，得到 (%q, %q)", head2, body2)
	}
}

// TestPortServing_真服务 vs 空端口 **这是压测入口的守门判据**：
// 只探 connect 会拿到"端口有人听"的假象（TIME_WAIT 残留），
// 从而把请求打到**上一个进程**上——假通过比失败更难查。
func TestPortServing_真服务vs空端口(t *testing.T) {
	// 起一个真的 echo 服务
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			// 半关闭后直接关（真服务行为），让客户端的 read 拿到 EOF
			go func(c net.Conn) {
				defer c.Close()
				_ = c.SetReadDeadline(time.Now().Add(time.Second))
				buf := make([]byte, 64)
				_, _ = c.Read(buf)
			}(c)
		}
	}()
	port := ln.Addr().(*net.TCPAddr).Port

	if !portServing(port) {
		t.Error("真服务应判为 serving")
	}

	// 关掉服务后再探：应判 false（不是"端口曾经有人听"）
	_ = ln.Close()
	time.Sleep(100 * time.Millisecond)

	// 換一个没人用的端口
	ln2, _ := net.Listen("tcp", "127.0.0.1:0")
	unused := ln2.Addr().(*net.TCPAddr).Port
	_ = ln2.Close()
	time.Sleep(100 * time.Millisecond)
	if portServing(unused) {
		t.Error("空闲端口不应判为 serving")
	}
}

// TestHTTPDriver_按ContentLength读 回归守卫：
// HTTP/1.1 keep-alive 下响应不关连接，若按"读到 EOF"读会干等到超时
// （项目记忆「别用 read_to_string 读 HTTP/1.1 响应」）。
func TestHTTPDriver_按ContentLength读(t *testing.T) {
	// 假服务：带 Content-Length 的响应 + **不关连接**（keep-alive）
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				_ = c.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
				buf := make([]byte, 512)
				_, _ = c.Read(buf) // 吃掉请求
				_, _ = c.Write([]byte("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"))
				// 故意不关连接：keep-alive 语义
				time.Sleep(3 * time.Second)
			}(c)
		}
	}()
	port := ln.Addr().(*net.TCPAddr).Port

	d, err := newHTTPDriver(port, "/x")
	if err != nil {
		t.Fatal(err)
	}
	defer d.close()

	done := make(chan error, 1)
	go func() { done <- d.roundtrip() }()
	select {
	case e := <-done:
		if e != nil {
			t.Fatalf("roundtrip 失败: %v", e)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("roundtrip 超时——说明在等一个永不到来的 EOF（keep-alive 下按 Content-Length 读才能走通）")
	}
}

// TestMQDriver_按NULL分帧 STOMP 帧尾是 NULL(0x00)，不能按行切
// （帧内可含 \n）。
func TestMQDriver_按NULL分帧(t *testing.T) {
	// 帧内含 \n 的多行负载
	payload := "line1\nline2\n"
	// 造一个 driver，直接测 readFrame 的帧界逻辑
	d := &mqDriver{}
	_ = payload
	_ = d
	// 用管道模拟：写 帧 + NULL
	c1, c2 := net.Pipe()
	go func() {
		_, _ = c1.Write([]byte("MESSAGE\nx:1\n\n" + payload + "\x00"))
		_ = c1.Close()
	}()
	mq := &mqDriver{conn: c2}
	if err := mq.readFrame(); err != nil {
		t.Fatalf("readFrame 失败: %v", err)
	}
	// 再喂一个**没有** NULL 的片段然后关闭 → 应报错（不能永远等）
	c3, c4 := net.Pipe()
	go func() {
		_, _ = c3.Write([]byte("no-null-here"))
		_ = c3.Close()
	}()
	mq2 := &mqDriver{conn: c4}
	if err := mq2.readFrame(); err == nil {
		t.Error("无 NULL 定界且连接关闭时应报错，否则会永远等")
	}
}

// TestWaitPort_活服务返回真 就绪判据：服务真在听才返回 true。
func TestWaitPort_活服务返回真(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	port := ln.Addr().(*net.TCPAddr).Port

	// listen 了但没 accept：连接会进 backlog ⇒ 也算"在听"
	if !waitPort(port, 2*time.Second) {
		t.Error("已 listen 的端口应判为就绪")
	}
}

// TestSummarize_统计 TPS 与分位。
func TestSummarize_统计(t *testing.T) {
	lats := []time.Duration{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}
	for i := range lats {
		lats[i] *= time.Millisecond
	}
	s := summarize(phaseResult{
		latencies: lats,
		errors:    2,
		elapsed:   2 * time.Second,
	})
	if s.n != 10 {
		t.Errorf("n = %d，期望 10", s.n)
	}
	// 10 次 / 2s = 5 tps
	if s.tps != 5 {
		t.Errorf("tps = %v，期望 5", s.tps)
	}
	if s.min != time.Millisecond || s.max != 10*time.Millisecond {
		t.Errorf("min/max 不对: %v/%v", s.min, s.max)
	}
	// 空结果不得 panic
	empty := summarize(phaseResult{})
	if empty.n != 0 || empty.tps != 0 {
		t.Errorf("空结果应全零，得到 %+v", empty)
	}
}

// TestDefaultPort 各 target 的默认端口（写错会打到别的服务上）。
func TestDefaultPort(t *testing.T) {
	want := map[string]int{"http": 11000, "tcp": 10002, "mq": 16161}
	for k, v := range want {
		if defaultPort[k] != v {
			t.Errorf("defaultPort[%s] = %d，期望 %d", k, defaultPort[k], v)
		}
	}
	// lang 的监控端口必须各异（否则同机跑会互踩）
	if langMetrics["lang-go"] == langMetrics["lang-rust"] {
		t.Error("lang-go 与 lang-rust 的监控端口必须不同")
	}
}

var _ = bytes.MinRead
