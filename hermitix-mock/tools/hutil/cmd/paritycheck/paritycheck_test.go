package paritycheck

import (
	"strings"
	"testing"
	"time"
)

// ---- canonical：本工具的核心口径 ----

// 键序不同、转义不同 → 必须判同（三侧 JSON 库键序本就不同）。
func TestCanonical_键序与转义被整平(t *testing.T) {
	a := canonical(`{"b":2,"a":1}`)
	b := canonical(`{"a":1,"b":2}`)
	if a != b {
		t.Fatalf("键序未被整平: %s vs %s", a, b)
	}
	if a != `{"a":1,"b":2}` {
		t.Fatalf("归一化结果不符: %s", a)
	}

	// HTML 转义（Go 的 encoding/json 默认把 < > & 转成 < 等）。
	x := canonical(`{"s":"<a>"}`)
	y := canonical(`{"s":"<a>"}`)
	if x != y {
		t.Fatalf("转义未被整平: %s vs %s", x, y)
	}
}

// **数组顺序不可整平**：数组有序，顺序不同是语义分歧。
func TestCanonical_数组序不整平(t *testing.T) {
	if canonical(`["a","b"]`) == canonical(`["b","a"]`) {
		t.Fatal("数组顺序被错误地整平了——那会掩盖真分歧")
	}
}

// 非 JSON **原样返回**：不能把"都是纯文本但不同"误判成"都不可解析所以相同"。
func TestCanonical_非JSON原样返回(t *testing.T) {
	const s = "plain text here"
	if canonical(s) != s {
		t.Fatalf("非 JSON 应原样返回, 得了 %q", canonical(s))
	}
}

// resultField：从原始文本取 result 字段（桥接"原始文本"与"解码值"两档口径）。
func TestResultField(t *testing.T) {
	if got := resultField(`{"ok":true,"result":42}`); got != "42" {
		t.Fatalf("resultField = %q, 想 42", got)
	}
	if got := resultField(`{"ok":true}`); got != "null" {
		t.Fatalf("缺 result 字段应为 null, 得了 %q", got)
	}
	if got := resultField(`not json`); got != "" {
		t.Fatalf("非 JSON 应为空串, 得了 %q", got)
	}
}

// ---- 传输层 ----

// splitHTTP：CRLF CRFL 切头/体；找不到分隔时体为空（不是把全文当体）。
func TestSplitHTTP(t *testing.T) {
	head, body := splitHTTP([]byte("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi"))
	if !strings.HasPrefix(head, "HTTP/1.1 200 OK") {
		t.Fatalf("head = %q", head)
	}
	if body != "hi" {
		t.Fatalf("body = %q, 想 hi", body)
	}

	head2, body2 := splitHTTP([]byte("只有一行没有分隔"))
	if body2 != "" {
		t.Fatalf("无分隔时 body 应为空, 得了 %q", body2)
	}
	if head2 != "只有一行没有分隔" {
		t.Fatalf("无分隔时 head 应为全文: %q", head2)
	}
}

// statusOf：从状态行解析码。
func TestStatusOf(t *testing.T) {
	if n := statusOf("HTTP/1.1 404 Not Found\r\nX: 1"); n != 404 {
		t.Fatalf("statusOf = %d, 想 404", n)
	}
	if n := statusOf(""); n != 0 {
		t.Fatalf("空 head 应 0, 得了 %d", n)
	}
}

// STOMP 帧：命令 / 头 / 体三段齐全。
func TestParseStomp(t *testing.T) {
	cmd, hdrs, body, err := parseStomp([]byte("MESSAGE\ncontent-type:application/json\n\n{\"a\":1}"))
	if err != nil {
		t.Fatal(err)
	}
	if cmd != "MESSAGE" {
		t.Fatalf("命令 = %q", cmd)
	}
	if hdrs["content-type"] != "application/json" {
		t.Fatalf("头 = %v", hdrs)
	}
	if body != `{"a":1}` {
		t.Fatalf("体 = %q", body)
	}
}

// fixed-header：magic + ver + type + 4B BE 长度 + 体。
func TestFixedHeader_帧结构(t *testing.T) {
	f := fixedReq(7, []byte("abc"))
	if len(f) != 8+3 {
		t.Fatalf("帧长 = %d, 想 11", len(f))
	}
	if f[0] != 0xAA || f[1] != 0x55 {
		t.Fatalf("magic = %x %x", f[0], f[1])
	}
	if f[3] != 7 {
		t.Fatalf("msgType = %d", f[3])
	}
	if f[4] != 0 || f[5] != 0 || f[6] != 0 || f[7] != 3 {
		t.Fatalf("长度字段 = %x", f[4:8])
	}
	if string(f[8:]) != "abc" {
		t.Fatalf("体 = %q", f[8:])
	}
}

// ---- shapes：一致性矩阵必须覆盖会分叉的类型 ----

// 八种 shape 一个不能少——早版只测 string/double 两种，其余六种纯属摆设，
// 而那几种恰是分歧高发区（整数带不带小数点 / 布尔大小写 / 数组 / byte[] / void）。
func TestShapes_覆盖八种(t *testing.T) {
	want := []string{"string", "double", "wholeDouble", "int", "boolean", "array", "base64", "void"}
	if len(shapes) != len(want) {
		t.Fatalf("shapes = %d 个, 想 %d", len(shapes), len(want))
	}
	seen := map[string]bool{}
	for _, s := range shapes {
		seen[s.name] = true
		if s.method == "" {
			t.Fatalf("%s 缺 method", s.name)
		}
	}
	for _, w := range want {
		if !seen[w] {
			t.Fatalf("缺 shape: %s", w)
		}
	}
}

// 每个 shape 的 method 都能在夹具源码里找到对应公共方法——否则那行是摆设。
func TestShapes_method在夹具里存在(t *testing.T) {
	for _, s := range shapes {
		if !strings.Contains(fixtureSrc, "public "+returnTypeOf(s)+" "+s.method+"(") {
			t.Fatalf("夹具里没有 %s 的方法（shape %s 是摆设）", s.method, s.name)
		}
	}
}

func returnTypeOf(s shape) string {
	switch s.name {
	case "string":
		return "String"
	case "double", "wholeDouble":
		return "double"
	case "int":
		return "int"
	case "boolean":
		return "boolean"
	case "array":
		return "String[]"
	case "base64": // byte[] echo(byte[] in) —— 返回类型不是 String
		return "byte[]"
	default:
		return "void"
	}
}

// ---- 小工具 ----

func TestSecs(t *testing.T) {
	if secs(0.5) != 500*time.Millisecond {
		t.Fatalf("secs(0.5) = %v", secs(0.5))
	}
}

func TestTail(t *testing.T) {
	if tail("abcdef", 3) != "def" {
		t.Fatalf("tail = %q", tail("abcdef", 3))
	}
	if tail("ab", 10) != "ab" {
		t.Fatalf("短串应原样: %q", tail("ab", 10))
	}
}

func TestMaxInt(t *testing.T) {
	if maxInt(1, 2) != 2 || maxInt(5, 3) != 5 {
		t.Fatal("maxInt 不对")
	}
}
