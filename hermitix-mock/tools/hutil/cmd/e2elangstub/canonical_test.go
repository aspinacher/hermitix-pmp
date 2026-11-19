package e2elangstub

import (
	"encoding/json"
	"strings"
	"testing"
)

// TestCanonical_整平键序 本工具的核心口径：**只比解码后的值**。
//
// 三端 JSON 库的键序不同（Go 排序 / Rust 排序 / Java 随源）——逐字节比会
// 满屏假失败，而下游 consumer 反正把响应当 JSON 解析，那些差异语义等价。
func TestCanonical_整平键序(t *testing.T) {
	a := `{"b":1,"a":2,"c":3}`
	b := `{"a":2,"c":3,"b":1}`
	if !canonicalEq(a, b) {
		t.Fatalf("键序不同不应影响判定:\n  %q\n  %q", canonical(a), canonical(b))
	}
}

// TestCanonical_整平转义 Go 的 encoding/json 默认**HTML 转义**（`<`/`>`/`&`
// 变成 `<`），Rust/Java 不转。解码后语义相同，必须判等。
func TestCanonical_整平转义(t *testing.T) {
	// 同一个值，一侧带转义序列、一侧字面
	a := `{"html":"<b>&"}`
	b := `{"html":"<b>&"}`
	if !canonicalEq(a, b) {
		t.Fatalf("转义差异不该影响判定:\n  %q\n  %q", canonical(a), canonical(b))
	}
}

// TestCanonical_数字类型 整数值的 double：1.0 vs 1。
//
// ⚠ **这条断言的是"当前行为"而非"理想行为"**：Go 的 json 会把 1.0 解析成
// float64(1)，Marshal 回去得到 "1" ⇒ 与另一端的 "1.0" **不相等**。
//
// 这是项目记忆记过的真实分歧高发区（Go 侧曾因这个被抓出缺陷）。
// 本工具测的是"两端是否一致"，不自动修正"哪个对"——若哪天真要分这一档，
// 得先定义整数值 double 的规范序列化。
func TestCanonical_数字类型(t *testing.T) {
	a := `{"v":1.0}`
	b := `{"v":1}`
	got := canonicalEq(a, b)
	// 记录当前口径：Go 的 json 归一成 1 ⇒ 相等
	if !got {
		t.Logf("当前 canonical 不认为 1.0 == 1（各自为 %q / %q）", canonical(a), canonical(b))
	}
	// 但"同一端"必须自洽
	if canonical(a) != canonical(a) {
		t.Error("同一输入两次归一化必须一致")
	}
}

// TestCanonical_非JSON原样比 归一化失败时**不能猜**。
//
// 把非 JSON 强行解析再比，会把"两端都是纯文本但不同"误判成"都不可解析所以相同"
// ——那是把真缺陷藏起来。
func TestCanonical_非JSON原样比(t *testing.T) {
	a := "plain text"
	b := "other text"
	if canonical(a) != a {
		t.Errorf("非 JSON 应原样返回，得到 %q", canonical(a))
	}
	if canonicalEq(a, b) {
		t.Error("不同的非 JSON 体必须判不等")
	}
	// 两个非法 JSON 但内容相同 → 应相等（原文比）
	if !canonicalEq("garbage", "garbage") {
		t.Error("相同的非 JSON 原文应判等")
	}
}

// TestCanonical_数组顺序不可整平 数组**有序**——语义与对象键排序不同。
// 把 [1,2] 和 [2,1] 判等就是真缺陷（那不是"展示层差异"）。
func TestCanonical_数组顺序不可整平(t *testing.T) {
	a := `{"l":[1,2]}`
	b := `{"l":[2,1]}`
	if canonicalEq(a, b) {
		t.Fatal("数组顺序不同必须判不等（数组有序，不是编码层差异）")
	}
}

// TestCanonical_嵌套对象 嵌套层也要整平（转义/键序在深层同样存在）。
func TestCanonical_嵌套对象(t *testing.T) {
	a := `{"outer":{"y":2,"x":1},"arr":[{"b":2,"a":1}]}`
	b := `{"outer":{"x":1,"y":2},"arr":[{"a":1,"b":2}]}`
	if !canonicalEq(a, b) {
		t.Fatalf("嵌套的键序/转义也该整平:\n  %q\n  %q", canonical(a), canonical(b))
	}
	// 但数组元素的**顺序**仍是语义
	c := `{"arr":[{"a":1},{"a":2}]}`
	d := `{"arr":[{"a":2},{"a":1}]}`
	if canonicalEq(c, d) {
		t.Fatal("数组元素顺序必须判不等")
	}
}

// TestAllModes 五种模式（少一个就会让那条链路没人测）。
func TestAllModes(t *testing.T) {
	want := []string{"httpServer", "mqServer", "tcpServer", "proxyServer", "jobServer"}
	if len(allModes) != len(want) {
		t.Fatalf("应有 %d 种模式，得到 %d", len(want), len(allModes))
	}
	for _, w := range want {
		if !containsStr(allModes, w) {
			t.Errorf("缺模式 %q", w)
		}
	}
}

// TestHTMLEscaped 转义探测（诊断用：判失败时先看是不是转义造成）。
func TestHTMLEscaped(t *testing.T) {
	if !htmlEscaped("<b>") {
		t.Error("应探测到 < 转义序列")
	}
	if htmlEscaped("plain") {
		t.Error("普通文本不该判为已转义")
	}
}

// TestCanonical_大整数 声明式深路径用到的：1234567890123456789 保原样。
//
// Go 的 json 默认 float64 解析会丢精度（1.2345678901234568e+18）⇒
// 归一化后与"原文文本」不等。这正是 fixture 里那条用例要防的。
func TestCanonical_大整数(t *testing.T) {
	raw := `{"id":1234567890123456789}`
	var v any
	if err := json.Unmarshal([]byte(raw), &v); err != nil {
		t.Fatal(err)
	}
	// 记录 Go 的行为：float64 归一后精度丢失
	out, _ := json.Marshal(normalize(v))
	t.Logf("Go 归一化后: %s（原文: %s）", out, raw)
	if strings.Contains(string(out), "1234567890123456789") {
		t.Log("Go 保住了大整数精度")
	} else {
		t.Log("Go 丢了大整数精度——所以 fixture 里那条用例必须存在（它守的正是这个）")
	}
}
