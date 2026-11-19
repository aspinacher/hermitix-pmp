package e2eext

import (
	"strings"
	"testing"
)

// TestParseMethods 从 /__api 响应取方法名。
//
// 两条关键：① 跨多个 service 要**全收**（不只看第一个）；
// ② 解析失败返回 nil 而不是空切片——调用方据此判 FAIL，
//
//	免得"解析失败"被蒙成"方法清单为空"（那是两种完全不同的病）。
func TestParseMethods(t *testing.T) {
	body := `{"services":[
	  {"name":"mybank.Tools","methods":[{"name":"ping"},{"name":"balance"}]},
	  {"name":"other.Svc","methods":[{"name":"nowMs"}]}
	]}`
	got := parseMethods(body)
	if len(got) != 3 {
		t.Fatalf("应收全 3 个方法（跨 service），得到 %d: %v", len(got), got)
	}
	if !sameSet(got, []string{"ping", "balance", "nowMs"}) {
		t.Fatalf("方法清单不对: %v", got)
	}

	// 坏 JSON 必须返回 nil（不是空切片）
	if got := parseMethods("not-json"); got != nil {
		t.Fatalf("坏 JSON 应返回 nil，得到 %v", got)
	}
	// 空结构也该是 nil/空（让调用方判 FAIL，而不是悄悄"0 个方法也过"）
	if got := parseMethods(`{"services":[]}`); len(got) != 0 {
		t.Fatalf("空 services 应无方法，得到 %v", got)
	}
}

// TestSameSet 集合比对（顺序无关）——判据是"恰好这三个、不多不少"。
func TestSameSet(t *testing.T) {
	if !sameSet([]string{"a", "b"}, []string{"b", "a"}) {
		t.Error("顺序无关：{a,b} 应等于 {b,a}")
	}
	if sameSet([]string{"a", "b"}, []string{"a"}) {
		t.Error("数量不同不应相等")
	}
	if sameSet([]string{"a", "a"}, []string{"a", "b"}) {
		t.Error("重复项不该蒙过（{a,a} != {a,b}）")
	}
	if sameSet(nil, []string{}) != true {
		t.Error("nil 与空切片应相等")
	}
}

// TestJsonResult 取 {"result":...} 的字符串值（用于 == "pong"）。
// TestJsonResult 取 {"result":...} 的字符串值（用于 == "pong"）。
//
// null 的取值是 **空串**：Go 对 *json.RawMessage 的 JSON null 会置 nil
// （2026-11-11 实测确认），于是 doc.Result == nil 走早返回分支。
// ⇒ null 结果永不等于 "pong"，判据方向天然安全。
func TestJsonResult(t *testing.T) {
	cases := map[string]string{
		`{"result":"pong"}`: "pong",
		`{"result":null}`:   "",
		`{"error":{...}}`:   "",
		`not-json`:          "",
	}
	for in, want := range cases {
		if got := jsonResult(in); got != want {
			t.Errorf("jsonResult(%s) = %q，期望 %q", in, got, want)
		}
	}
}

// TestJsonNumber 取数值（用于 1520.40 == 1520.4）。
//
// **收窄是判据**：Java 的 double 1520.40 序列化成 1520.4，
// 若比对把 1520.40 当字符串比就会假失败（两端其实是同一个值）。
func TestJsonNumber(t *testing.T) {
	if got := jsonNumber(`{"result":1520.4}`); got != 1520.4 {
		t.Fatalf("应取到 1520.4，得到 %v", got)
	}
	if got := jsonNumber(`{"result":1520.40}`); got != 1520.4 {
		t.Fatalf("1520.40 应读作 1520.4（JSON 数值同一），得到 %v", got)
	}
	if got := jsonNumber(`{"result":null}`); got != 0 {
		t.Fatalf("null 应给 0（交由调用方判 FAIL），得到 %v", got)
	}
}

// Test业务异常判据 500 + error.type 含 IllegalArgumentException + 无堆栈。
//
// 用**真实落盘过的那份 body** 当样例（见 .tmp/e2e-ext-error.json 的运行产物），
// 三条同时满足才算"错误结构正确"——少一条都说明扩展层把不该暴露的露了。
func Test业务异常判据(t *testing.T) {
	real := `{"error":{"type":"com.bb_docs.hermitix.mock.server.extensions.ExtensionInvoker$InvocationException","message":"java.lang.IllegalArgumentException: accountNo invalid"}}`
	if !businessErrOK(500, real) {
		t.Fatal("真实的 500 错误结构应通过判据")
	}
	// 漏了堆栈就不行？不——这条是"有堆栈"的反例：真泄露堆栈时必须判失败
	leaky := `{"error":{"type":"...$InvocationException","message":"...\n\tat com.foo.Bar(Bar.java:1)"}}`
	if businessErrOK(500, leaky) {
		t.Fatal("含 at （堆栈）时必须判失败——不该把堆栈暴露给调用方")
	}
	// 缺异常类型也不行
	if businessErrOK(500, `{"error":{"type":"X","message":"boom"}}`) {
		t.Fatal("message 不含 IllegalArgumentException 必须判失败")
	}
	// 非 500 也不行（业务异常必须是 500）
	if businessErrOK(200, real) {
		t.Fatal("200 必须判失败——业务异常不是成功")
	}
}

func businessErrOK(st int, body string) bool {
	return st == 500 &&
		strings.Contains(body, "IllegalArgumentException") &&
		!strings.Contains(body, "at ")
}
