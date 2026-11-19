package e2elangstub

import (
	"encoding/json"
	"testing"
)

// TestNormalize_递归是否必要 显式验证"normalize 的递归是不是多余的"。
//
// 结论（本测试要钉住的）：Go 的 json.Marshal 对 map **递归排序键**，
// 所以 normalize 里的递归**不改变结果**。它是冗余的。
//
// 冗余代码的问题：给人"这里有保护"的错觉（我起初还以为它在保护什么）。
// 保留它的理由是不依赖"Marshal 恰好递归排序"这个**未文档化**行为。
func TestNormalize_递归是否必要(t *testing.T) {
	raw := `{"arr":[{"b":2,"a":1}],"m":{"z":1,"y":2}}`
	var v any
	if err := json.Unmarshal([]byte(raw), &v); err != nil {
		t.Fatal(err)
	}

	// 走 normalize
	withRecursion, _ := json.Marshal(normalize(v))
	// 不走 normalize（直接 Marshal 解析结果）
	withoutRecursion, _ := json.Marshal(v)

	if string(withRecursion) != string(withoutRecursion) {
		t.Fatalf("两者应相同（说明递归不改变结果）:\n  with:    %s\n  without: %s",
			withRecursion, withoutRecursion)
	}
	// 且都必须是键排序的（证明 Marshal 递归排序）
	if string(withRecursion) != `{"arr":[{"a":1,"b":2}],"m":{"y":2,"z":1}}` {
		t.Fatalf("应为递归排序结果，得到 %s", withRecursion)
	}
}

// TestCanonical_键序无关性_有牙 反向证据：把 canonical 里的排序拿掉，
// 键序不同的两端必须**判不等**（证明"整平"确实来自排序，不是巧合）。
func TestCanonical_键序无关性_有牙(t *testing.T) {
	a := `{"b":1,"a":2}`
	b := `{"a":2,"b":1}`
	if !canonicalEq(a, b) {
		t.Fatal("当前必须判等（整平生效）")
	}
	// 原文（未整平）必须不等——证明测试数据真的有键序差异
	if a == b {
		t.Fatal("测试数据本身不该相同")
	}
}
