package gendecl

import (
	"encoding/base64"
	"strings"
	"testing"
)

// TestEmit_列表与键同列 **PyYAML 口径**（这是实测对齐过的一条）：
//
//	tags:
//	- a
//
// 而不是 tags 再缩一级。差了 4 字节就与 Python 版不一致。
func TestEmit_列表与键同列(t *testing.T) {
	n := Map([]string{"json"}, []Node{
		Map([]string{"tags"}, []Node{List([]Node{Str("a"), Str("b")})}),
	})
	got := EmitYAML(n)
	want := "json:\n  tags:\n  - a\n  - b\n"
	if got != want {
		t.Fatalf("列表应与键同列:\n got: %q\nwant: %q", got, want)
	}
}

// TestEmit_回显占位裸写 ${...} 不加引号——PyYAML 实测对它也不加，
// 且这份 yaml 是给人手改的（注释让人把路径参数改成 ${path.xxx}）。
func TestEmit_回显占位裸写(t *testing.T) {
	got := EmitYAML(Map([]string{"acct"}, []Node{Str("${query.acct}")}))
	if got != "acct: ${query.acct}\n" {
		t.Fatalf("回显占位应裸写，得到 %q", got)
	}
}

// TestEmit_像非字符串的字符串要加引号 "1.0"/"true"/"null" 这类**字符串**
// 必须加单引号，否则回放时会被解析成数字/布尔（值类型就变了）。
// PyYAML 对它们正是加单引号。
func TestEmit_像非字符串的字符串要加引号(t *testing.T) {
	cases := map[string]string{
		"1.0":  "a: '1.0'\n",
		"true": "a: 'true'\n",
		"null": "a: 'null'\n",
		"yes":  "a: 'yes'\n",
	}
	for in, want := range cases {
		got := EmitYAML(Map([]string{"a"}, []Node{Str(in)}))
		if got != want {
			t.Errorf("Str(%q) 应渲染成 %q，得到 %q", in, want, got)
		}
	}
}

// TestEmit_真数字不加引号 数字/布尔作为**标量节点**（不是字符串）时裸写。
func TestEmit_真数字不加引号(t *testing.T) {
	got := EmitYAML(Map([]string{"n"}, []Node{Scalar("200")}))
	if got != "n: 200\n" {
		t.Fatalf("数字标量应裸写，得到 %q", got)
	}
}

// TestEmit_键序保持 同一份 Node 两次渲染必须一致（Go map 随机 ⇒ 这是回归守卫）。
func TestEmit_键序保持(t *testing.T) {
	build := func() Node {
		return Map([]string{"method", "path", "response"},
			[]Node{Str("GET"), Str("/x"), Map([]string{"status"}, []Node{Scalar("200")})})
	}
	a, b := EmitYAML(build()), EmitYAML(build())
	if a != b {
		t.Fatalf("同结构两次渲染应一致:\n%q\n%q", a, b)
	}
	if !strings.HasPrefix(a, "method: GET\npath: /x\nresponse:\n") {
		t.Fatalf("键序应保持书写序，得到 %q", a)
	}
}

// TestGenerate_text回落原串 **回归守卫**（我第一版的真 bug）：
// 非 JSON 体且整体不等于任何请求值时，`text:` 必须是**原串**，
// 不是空串。写成 index[body] 未命中会给 ""，把一段明文响应体清空。
func TestGenerate_text回落原串(t *testing.T) {
	rec := Record{
		Method:       "POST",
		URI:          "/api/x",
		ClientStatus: 500,
		RespBodyB64:  b64("plain text body"),
	}
	tx, _ := Generate(rec)
	got := EmitYAML(tx)
	if !strings.Contains(got, "text: plain text body") {
		t.Fatalf("非 JSON 体应原样落 text:，得到:\n%s", got)
	}
	if strings.Contains(got, "text: \"\"") {
		t.Fatalf("未命中索引时不得落空串（那是把响应体清空）:\n%s", got)
	}
}

// TestGenerate_响应头不做回显替换 头是元数据，替换会让"客户端改请求头、
// 挡板响应头跟着变"。Python 版实测踩过（Content-Type 被误写成 ${header.*}）。
func TestGenerate_响应头不做回显替换(t *testing.T) {
	rec := Record{
		Method:       "GET",
		URI:          "/api/x?ct=application/json",
		ClientStatus: 200,
		ReqHeaders:   map[string][]string{"ct": {"application/json"}},
		RespHeaders:  map[string][]string{"Content-Type": {"application/json"}},
		RespBodyB64:  b64("{}"),
	}
	tx, _ := Generate(rec)
	got := EmitYAML(tx)
	if !strings.Contains(got, "Content-Type: application/json") {
		t.Fatalf("响应头应照抄字面，得到:\n%s", got)
	}
	if strings.Contains(got, "${header.") {
		t.Fatalf("响应头不得被回显替换:\n%s", got)
	}
}

// TestGenerate_保留头不照抄 Content-Length/Connection/Transfer-Encoding 由引擎掌管。
func TestGenerate_保留头不照抄(t *testing.T) {
	rec := Record{
		ClientStatus: 200,
		RespHeaders: map[string][]string{
			"Content-Length":    {"123"},
			"Connection":        {"keep-alive"},
			"Transfer-Encoding": {"chunked"},
			"X-Resp":            {"OK"},
		},
		RespBodyB64: b64("{}"),
	}
	tx, _ := Generate(rec)
	got := EmitYAML(tx)
	if !strings.Contains(got, "X-Resp: OK") {
		t.Fatalf("普通响应头应保留，得到:\n%s", got)
	}
	for _, h := range []string{"Content-Length", "Connection", "transfer-encoding"} {
		if strings.Contains(got, h+":") {
			t.Errorf("保留头 %s 不该照抄:\n%s", h, got)
		}
	}
}

// TestDecodeOrdered_保序 Go 的 map 遍历随机，这里必须显式保序。
func TestDecodeOrdered_保序(t *testing.T) {
	v, err := DecodeOrdered([]byte(`{"b":1,"a":2,"c":3}`))
	if err != nil {
		t.Fatal(err)
	}
	o, ok := v.(Ordered)
	if !ok {
		t.Fatalf("应解析成 Ordered，得到 %T", v)
	}
	want := []string{"b", "a", "c"}
	if len(o.Keys) != len(want) {
		t.Fatalf("键数不对: %v", o.Keys)
	}
	for i, k := range want {
		if o.Keys[i] != k {
			t.Fatalf("键序应保持原文: got %v want %v", o.Keys, want)
		}
	}
}

// TestDecodeOrdered_数字原文保留 1.0 不得被归一成 1（回放要与录制一致）。
func TestDecodeOrdered_数字原文保留(t *testing.T) {
	v, err := DecodeOrdered([]byte(`{"r":1.0}`))
	if err != nil {
		t.Fatal(err)
	}
	o := v.(Ordered)
	s, ok := o.Vals["r"].(interface{ String() string })
	if !ok {
		t.Fatalf("数字应是 json.Number（保原文），得到 %T", o.Vals["r"])
	}
	if s.String() != "1.0" {
		t.Fatalf("1.0 应保留为 1.0，得到 %q", s.String())
	}
}

// b64 测试辅助：UTF-8 文本 → base64（录制的体都是 base64）。
func b64(s string) string {
	return base64.StdEncoding.EncodeToString([]byte(s))
}
