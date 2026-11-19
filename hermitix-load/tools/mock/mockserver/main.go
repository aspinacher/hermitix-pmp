// hermitix-load 压测目标 mock 服务（tools/mock/mockserver.py 的 Go 翻译）。
//
// 提供可控制耗时与错误的接口，用于验证：
//   - TPS / RT 的量级关系
//   - 三种流控模式的行为差异
//   - 错误六分类各自能触发
//   - 浏览器模式的子资源展开
//
// 只用标准库 net/http 实现，不引入依赖。这是压测的"靶子"：端点、端口、
// 状态码、响应头、响应体、延迟与错误注入行为必须与 Python 原版等价——
// 行为漂移会让下游 verify 全套假红/假绿。已按"两端口并跑、逐字节对拍"
// 做过等价性验收（python 原版 vs 本版），对拍结论见当次验收报告。
package main

import (
	"bytes"
	"compress/gzip"
	"fmt"
	"io"
	"log"
	"math"
	"math/rand"
	"net"
	"net/http"
	"os"
	"os/signal"
	"runtime"
	"strconv"
	"strings"
	"sync/atomic"
	"time"
	"unicode/utf8"
)

// 可通过环境变量控制的服务端行为，与原版同名同默认值。
var (
	slowMs    = envInt("MOCK_SLOW_MS", 0)
	errorRate = envFloat("MOCK_ERROR_RATE", 0.0)
	port      = envInt("MOCK_PORT", 18080)
	// 确定性模式：消除调度抖动，供跨语言实现的指标比对使用（docs/13）。
	// 开启后 /fixed、/err/N、/tx/N 走固定响应体 + 可预测计数。
	deterministic = os.Getenv("MOCK_DETERMINISTIC") == "1"
	// MOCK_DELAY_MS 在 Python 原版里就是"解析了但没人用"的死配置——
	// 真正生效的延迟只认 MOCK_SLOW_MS。这里同样只解析不使用，
	// 保证环境变量层面的行为完全一致（省得有人对着环境变量找现象）。
	_ = envInt("MOCK_DELAY_MS", 50)

	countFile = os.Getenv("MOCK_COUNT_FILE")
	debug     = os.Getenv("MOCK_DEBUG") != ""

	start   = time.Now()
	counter atomic.Int64

	serverToken = "BaseHTTP/0.6 Go/mockserver-go"
)

// 确定性模式下每个请求的响应体固定长度，排除序列化差异。
var fixedBody = bytes.Repeat([]byte("x"), 200)

// /page 的响应体，与原版逐字节一致（含换行，末尾无换行符）。
const pageHTML = `<!DOCTYPE html>
<html><head>
<link rel="stylesheet" href="/app.css">
<link rel="preload" as="font" href="/font.woff2">
<script src="/app.js"></script>
<script src="/deferred.js" defer></script>
</head><body>
<h1>mock page</h1>
<img src="/logo.png">
<img srcset="/hero-1x.jpg 1x, /hero-2x.jpg 2x">
<img loading="lazy" src="/below.png">
</body></html>`

// errPageTemplate 与 Python 3.14 http.server 内建错误页逐字节一致
// （真机抓包核对过），未知方法（如 PUT）的 501 响应用它拼装。
const errPageTemplate = `<!DOCTYPE HTML>
<html lang="en">
    <head>
        <meta charset="utf-8">
        <style type="text/css">
            :root {
                color-scheme: light dark;
            }
        </style>
        <title>Error response</title>
    </head>
    <body>
        <h1>Error response</h1>
        <p>Error code: %d</p>
        <p>Message: %s.</p>
        <p>Error code explanation: %d - %s.</p>
    </body>
</html>
`

// 带子资源的静态文件集合，类型沿用原版规则：.css 给 text/css，其余一律
// application/javascript（原版只按后缀二分，png/jpg 也不例外）。
var assets = []string{
	"/app.css", "/app.js", "/deferred.js", "/font.woff2",
	"/logo.png", "/hero-1x.jpg", "/hero-2x.jpg", "/below.png",
}

func envInt(name string, def int) int {
	v := os.Getenv(name)
	if v == "" {
		return def
	}
	n, err := strconv.Atoi(v)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[mock服务] 环境变量 %s=%q 不是整数: %v\n", name, v, err)
		os.Exit(1)
	}
	return n
}

func envFloat(name string, def float64) float64 {
	v := os.Getenv(name)
	if v == "" {
		return def
	}
	f, err := strconv.ParseFloat(v, 64)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[mock服务] 环境变量 %s=%q 不是数字: %v\n", name, v, err)
		os.Exit(1)
	}
	return f
}

func bump() int64 { return counter.Add(1) }

// delay 只认 MOCK_SLOW_MS（原版 _delay 的语义）。
//
// 注意：曾尝试用单调时钟补偿 sleep 超调（busy-wait），实测
// （tools/lib/dbg_verify_deterministic.py）证伪：压测负载下 busy-wait
// 与 sleep 同样受调度影响，还白多吃一个核。所以"确定性"不靠精确 sleep，
// 靠的是固定响应体 + 可预测计数。
func delay() {
	if slowMs > 0 {
		time.Sleep(time.Duration(slowMs) * time.Millisecond)
	}
}

func main() {
	addr := fmt.Sprintf("127.0.0.1:%d", port)
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[mock服务] 监听失败: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("[mock服务] 监听 127.0.0.1:%d\n", port)
	fmt.Printf("[mock服务] 慢接口延迟 %dms，错误率 %s\n", slowMs, fmt.Sprintf("%.0f%%", errorRate*100))
	fmt.Println("[mock服务] Ctrl+C 停止；实时请求数见 /stats")

	srv := &http.Server{Handler: http.HandlerFunc(dispatch)}
	// 原版把 log_message 覆盖成空函数：压测中不打访问日志，连解析
	// 错误都静默（否则日志自己成为瓶颈）。这里同样全静默。
	srv.ErrorLog = log.New(io.Discard, "", 0)
	go func() {
		if err := srv.Serve(ln); err != nil && err != http.ErrServerClosed {
			fmt.Fprintf(os.Stderr, "[mock服务] 服务异常退出: %v\n", err)
			os.Exit(1)
		}
	}()

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, os.Interrupt)
	<-sig
	fmt.Println("\n[mock服务] 停止")
	srv.Close()
}

// reqCtx 收拢每个请求要反复用的两份路径：full 对应原版 self.path（含
// query，计数文件写它），path 是去掉 query 后的（路由与回显用它）。
type reqCtx struct {
	w    http.ResponseWriter
	r    *http.Request
	full string
	path string
}

func dispatch(w http.ResponseWriter, r *http.Request) {
	// 仅在 MOCK_DEBUG 下打印请求行，用于定位"请求没到 do_POST"这类问题。
	// parse 层面失败（Go 的 net/http 在 handler 之前就回 400）看不到，
	// 这与原版"parse_request 失败不打日志"的限制一致。
	if debug {
		fmt.Fprintf(os.Stderr, "REQ method=%s line=%s\n", pyRepr(r.Method), pyRepr(r.RequestURI))
	}
	defer func() {
		// 原版 handler 抛异常时 socketserver 把栈打进 stderr、当次连接
		// 断掉不回包；这里同样只记日志不回包（MOCK_DEBUG 下多一行
		// HANDLE_ERR，与原版包的那层一致）。
		if rec := recover(); rec != nil {
			if debug {
				fmt.Fprintf(os.Stderr, "HANDLE_ERR line=%s err=%v\n", pyRepr(r.RequestURI), rec)
			}
			fmt.Fprintf(os.Stderr, "[mock服务] 处理请求出错: %v\n", rec)
		}
	}()
	c := &reqCtx{w: w, r: r, full: r.RequestURI, path: stripQuery(r.RequestURI)}
	switch r.Method {
	case "GET":
		c.doGet()
	case "POST":
		c.doPost()
	case "HEAD":
		c.doHead()
	default:
		// 原版走 BaseHTTPRequestHandler.send_error 的 501 错误页。
		c.unsupported()
	}
}

func (c *reqCtx) doGet() {
	delay()
	if c.maybeFail() {
		bump()
		c.send(503, []byte("service unavailable"), "text/plain; charset=utf-8", nil)
		return
	}

	if deterministic && c.path == "/fixed" {
		bump()
		delay()
		c.send(200, fixedBody, "application/octet-stream", nil)
		return
	}

	if deterministic && strings.HasPrefix(c.path, "/err/") {
		bump()
		delay()
		// 每 RATE 个请求失败一个，错误率精确。
		every := 0
		if n, err := strconv.Atoi(c.path[strings.LastIndex(c.path, "/")+1:]); err == nil {
			every = n
		}
		// 注意：与原版逐行对齐，计数器在这里加两次——上面一次、条件里
		// 一次（原版 `if every > 0 and (bump() % every == 0)`）。副作用是
		// /err/2 会 100% 失败：这是原版自带的怪癖，不是 bug，改了它
		// 确定性比对就对不上了。
		if every > 0 {
			if n := bump(); n%int64(every) == 0 {
				c.send(500, []byte("fixed error"), "text/plain; charset=utf-8", nil)
				return
			}
		}
		c.send(200, fixedBody, "application/octet-stream", nil)
		return
	}

	if deterministic && strings.HasPrefix(c.path, "/tx/") {
		bump()
		delay()
		c.send(200, fixedBody, "application/octet-stream", nil)
		return
	}

	if c.path == "/health" {
		bump()
		c.sendJSON(fmt.Sprintf(`{"ok": true, "ts": %s}`,
			pyFloat(float64(time.Now().UnixNano()) / 1e9)))
		return
	}

	if c.path == "/order" {
		bump()
		c.sendJSON(fmt.Sprintf(`{"orderId": "O%d", "status": "PAID", "amount": "320.00"}`,
			time.Now().UnixMilli()))
		return
	}

	if c.path == "/slow" {
		bump()
		time.Sleep(500 * time.Millisecond) // 固定慢接口，用于验证超时分类
		c.sendJSON(`{"slow": true}`)
		return
	}

	if c.path == "/page" {
		// 带子资源的页面，用于验证浏览器模式的资源展开
		bump()
		c.send(200, []byte(pageHTML), "text/html; charset=utf-8", nil)
		return
	}

	if ctype, ok := assetType(c.path); ok {
		bump()
		c.send(200, append([]byte("/* mock asset */ "), c.path...), ctype, nil)
		return
	}

	if c.path == "/gzip" {
		bump()
		// 原版这条不走 _send：不写计数文件，响应头也是手写的。
		// gzip 头里的 MTIME/OS 字节是实现相关的（Python 写当前时间，
		// Go 写零值），解压后的负载一致——对拍时按解压内容比对。
		var buf bytes.Buffer
		zw := gzip.NewWriter(&buf)
		zw.Write(bytes.Repeat([]byte("x"), 2048))
		zw.Close()
		h := c.w.Header()
		h.Set("Server", serverToken)
		h.Set("Content-Type", "text/plain")
		h.Set("Content-Encoding", "gzip")
		h.Set("Content-Length", strconv.Itoa(buf.Len()))
		h.Set("Connection", "keep-alive")
		c.w.WriteHeader(200)
		c.w.Write(buf.Bytes())
		return
	}

	bump()
	c.sendJSON(fmt.Sprintf(`{"path": %s, "uptime": %s}`,
		pyJSONString(c.path), pyFloat(round1(time.Since(start).Seconds()))))
}

func (c *reqCtx) doPost() {
	delay()
	// 必须把 body 读干净：单次 read 可能读不满，残留数据会让 keep-alive
	// 连接上的下一个请求行错位。Go 的 net/http 会按 Content-Length 取
	// body，这里显式读一次与原版"读满"的语义对齐。
	raw, _ := io.ReadAll(c.r.Body)

	if c.maybeFail() {
		bump()
		c.send(500, []byte("internal error"), "text/plain; charset=utf-8", nil)
		return
	}

	if c.path == "/login" {
		bump()
		// 下发 Cookie，用于验证会话隔离。走统一的 send：手写响应序列
		// 容易漏发响应头，客户端会误判连接可复用，下一个请求就收到 501。
		c.send(200, []byte(`{"token": "mock-token"}`), "application/json",
			map[string]string{"Set-Cookie": "SID=mock-session-abc; Path=/"})
		return
	}

	if c.path == "/submit" {
		bump()
		if len(raw) == 0 {
			c.send(400, []byte("missing body"), "text/plain; charset=utf-8", nil)
			return
		}
		echo := raw
		if len(echo) > 64 {
			echo = echo[:64]
		}
		c.sendJSON(fmt.Sprintf(`{"received": %d, "echo": %s}`,
			len(raw), pyJSONString(decodeUTF8Replace(echo))))
		return
	}

	bump()
	c.sendJSON(fmt.Sprintf(`{"posted": %s, "bytes": %d}`,
		pyJSONString(c.path), len(raw)))
}

func (c *reqCtx) doHead() {
	bump()
	// 原版不走 _send：没有 Content-Type、没有 Connection，也不写计数文件。
	h := c.w.Header()
	h.Set("Server", serverToken)
	h.Set("Content-Length", "0")
	c.w.WriteHeader(200)
}

// unsupported 对应原版对未知方法的 501 错误页。唯一没法复刻的是状态行
// 的 reason phrase：Python 发 "501 Unsupported method ('PUT')"（自定义
// 短语），Go 的 net/http 只能发标准短语 "Not Implemented"，客户端按
// 状态码判断，不受影响。
func (c *reqCtx) unsupported() {
	msg := fmt.Sprintf("Unsupported method (%s)", pyRepr(c.r.Method))
	body := fmt.Sprintf(errPageTemplate, 501, htmlEscape(msg), 501, "Server does not support this operation")
	h := c.w.Header()
	h.Set("Server", serverToken)
	h.Set("Connection", "close")
	h.Set("Content-Type", "text/html;charset=utf-8")
	h.Set("Content-Length", strconv.Itoa(len(body)))
	c.w.WriteHeader(501)
	c.w.Write([]byte(body))
}

// maybeFail 对应原版 _maybe_fail：确定性模式下不走随机——随机错误率
// 每次分布都不同，无法用于跨语言实现的精确比对。
func (c *reqCtx) maybeFail() bool {
	if deterministic {
		return false
	}
	return errorRate > 0 && rand.Float64() < errorRate
}

// send 对应原版 _send：统一出口，保证每个响应都带齐 Content-Type /
// Content-Length / Connection，客户端才不会误判连接可复用。
func (c *reqCtx) send(code int, body []byte, ctype string, extra map[string]string) {
	c.count(code)
	h := c.w.Header()
	h.Set("Server", serverToken)
	h.Set("Content-Type", ctype)
	for k, v := range extra {
		h.Set(k, v)
	}
	h.Set("Content-Length", strconv.Itoa(len(body)))
	// 支持 keep-alive：不关连接，压测的连接复用率才有意义
	h.Set("Connection", "keep-alive")
	c.w.WriteHeader(code)
	c.w.Write(body)
}

func (c *reqCtx) sendJSON(body string) {
	c.send(200, []byte(body), "application/json", nil)
}

// count 对应原版 count_response：每个响应追加一行到计数文件。
// 调试专用：stderr 重定向在某些环境下会丢输出，而"到底收到几个请求"
// 是定位协议层问题的关键事实。路径写的是含 query 的原始请求目标。
func (c *reqCtx) count(code int) {
	if countFile == "" {
		return
	}
	f, err := os.OpenFile(countFile, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		// 原版这里 open 失败会抛异常、当次请求断连不回包（服务本身
		// 继续活着）；panic 交给 dispatch 的 recover，行为一致。
		panic(fmt.Errorf("打开计数文件失败: %w", err))
	}
	// 原版用文本模式写文件，Windows 下 \n 会被翻译成 \r\n；Go 的写入
	// 没有文本模式，按 GOOS 补上同样的换行，计数文件才能字节级一致。
	eol := "\n"
	if runtime.GOOS == "windows" {
		eol = "\r\n"
	}
	fmt.Fprintf(f, "RESP %d %s %s%s", code, c.r.Method, c.full, eol)
	f.Close()
}

func assetType(path string) (string, bool) {
	for _, a := range assets {
		if path == a {
			if strings.HasSuffix(path, ".css") {
				return "text/css", true
			}
			return "application/javascript", true
		}
	}
	return "", false
}

func stripQuery(full string) string {
	if i := strings.IndexByte(full, '?'); i >= 0 {
		return full[:i]
	}
	return full
}

// pyFloat 对应 json.dumps 对 float 的输出（repr 风格）：最短可往返的
// 十进制、整数带 ".0"、科学计数法的切换阈值与格式和 Python 对齐。
// 手写而不是用 encoding/json，是因为 Go 对大数会输出指数形式
// （1.7e+09），Python 原版是 1699999999.123456 这样的定点形式。
func pyFloat(v float64) string {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return "0.0" // 原版到不了这个分支，防御一下
	}
	abs := math.Abs(v)
	if v != 0 && (abs >= 1e16 || abs < 1e-4) {
		return strconv.FormatFloat(v, 'e', -1, 64)
	}
	s := strconv.FormatFloat(v, 'f', -1, 64)
	if !strings.Contains(s, ".") {
		s += ".0"
	}
	return s
}

// round1 对应 Python round(x, 1)：银行家舍入（半数取偶）。
func round1(v float64) float64 {
	return math.RoundToEven(v*10) / 10
}

// pyJSONString 对应 json.dumps(..., ensure_ascii=False) 的字符串转义：
// 只转义引号、反斜杠与控制字符，非 ASCII 原样输出。
func pyJSONString(s string) string {
	var b strings.Builder
	b.WriteByte('"')
	for _, r := range s {
		switch r {
		case '"':
			b.WriteString(`\"`)
		case '\\':
			b.WriteString(`\\`)
		case '\b':
			b.WriteString(`\b`)
		case '\f':
			b.WriteString(`\f`)
		case '\n':
			b.WriteString(`\n`)
		case '\r':
			b.WriteString(`\r`)
		case '\t':
			b.WriteString(`\t`)
		default:
			if r < 0x20 {
				fmt.Fprintf(&b, `\u%04x`, r)
			} else {
				b.WriteRune(r)
			}
		}
	}
	b.WriteByte('"')
	return b.String()
}

// decodeUTF8Replace 等价于 bytes.decode("utf-8", errors="replace")：
// 每个"最大子部分"（Unicode 建议的 RFC 3629 语义）替换成一个 U+FFFD，
// 而不是 Go 默认的逐字节替换——截断的多字节序列（如 \xe4\xbd）在
// Python 里只算一个坏字符，Go 逐字节会出两个，回显就对不上了。
func decodeUTF8Replace(b []byte) string {
	if utf8.Valid(b) {
		return string(b)
	}
	var sb strings.Builder
	for i := 0; i < len(b); {
		r, size := utf8.DecodeRune(b[i:])
		if r != utf8.RuneError || size != 1 {
			sb.WriteRune(r)
			i += size
			continue
		}
		sb.WriteRune(utf8.RuneError)
		i += malformedLen(b[i:])
	}
	return sb.String()
}

// malformedLen 返回从开头开始的畸形序列长度（最大子部分）。
func malformedLen(b []byte) int {
	var need int
	var lo, hi byte = 0x80, 0xBF
	switch {
	case b[0] < 0xC2:
		return 1 // 0x80..0xC1：孤立继续字节或过长的 2 字节头
	case b[0] < 0xE0:
		need = 2
	case b[0] < 0xF0:
		need = 3
		switch b[0] {
		case 0xE0:
			lo = 0xA0 // E0 的第二字节不许低于 A0（防过长）
		case 0xED:
			hi = 0x9F // ED 的第二字节不许高于 9F（防代理区）
		}
	default:
		if b[0] > 0xF4 {
			return 1
		}
		need = 4
		switch b[0] {
		case 0xF0:
			lo = 0x90
		case 0xF4:
			hi = 0x8F
		}
	}
	for i := 1; i < need; i++ {
		if i >= len(b) {
			return i // 截断：已收到的前缀整体算一个子部分
		}
		lo2, hi2 := lo, hi
		if i > 1 {
			lo2, hi2 = 0x80, 0xBF
		}
		if b[i] < lo2 || b[i] > hi2 {
			return i // 非法继续字节：子部分不含它，下一轮从它开始
		}
	}
	return need
}

// pyRepr 近似模拟 Python 的 repr()，用于 MOCK_DEBUG 日志与 501 错误页
// 里的方法名（原版用 %r），保证输出对齐。
func pyRepr(s string) string {
	quote := byte('\'')
	if strings.ContainsRune(s, '\'') && !strings.ContainsRune(s, '"') {
		quote = '"'
	}
	var b strings.Builder
	b.WriteByte(quote)
	for _, r := range s {
		switch {
		case r == '\n':
			b.WriteString(`\n`)
		case r == '\r':
			b.WriteString(`\r`)
		case r == '\t':
			b.WriteString(`\t`)
		case r == '\\':
			b.WriteString(`\\`)
		case r == rune(quote):
			b.WriteByte('\\')
			b.WriteByte(quote)
		case r < 0x20 || r == 0x7f:
			fmt.Fprintf(&b, `\x%02x`, r)
		default:
			b.WriteRune(r)
		}
	}
	b.WriteByte(quote)
	return b.String()
}

// htmlEscape 对应 Python html.escape(s, quote=False)：只转义 &、<、>。
// 转义串用拼接写出，避免源码里出现 HTML 实体被编辑器规范化。
func htmlEscape(s string) string {
	var b strings.Builder
	for _, r := range s {
		switch r {
		case '&':
			b.WriteString("&" + "amp;")
		case '<':
			b.WriteString("&" + "lt;")
		case '>':
			b.WriteString("&" + "gt;")
		default:
			b.WriteRune(r)
		}
	}
	return b.String()
}
