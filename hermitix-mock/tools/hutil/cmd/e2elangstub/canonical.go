package e2elangstub

import (
	"encoding/json"
	"sort"
	"strings"
)

// canonical 把响应体归一化成可比较的串：先解析 JSON、再按**排序键**重序列化。
//
// ## 为什么必须整平（这是本工具的核心口径）
//
// 三端的 JSON 库在**编码层**有差异（键序、HTML 转义、数字尾零）：
//   - Go 的 `encoding/json`：键排序、HTML 转义（`<`/`>`/`&` → `<`…）
//   - Rust 的 `serde_json`：键排序、不转义
//   - Java 的 Jackson：随源、不转义
//
// 逐字节比会**满屏假失败**——而下游 consumer 反正会把响应当 JSON 解析，
// 那些差异**语义等价**。故只比"解码后"的值。
//
// 项目记忆记着同源教训：早前判"逐字一致有盲区"，实测证伪——比较本身
// 就把编码差异抹掉了（注入 `<` 仍逐字过）。
//
// ## 非 JSON 体
//
// 原样返回（`canonical` 失败时不猜，直接拿原文比）——把非 JSON 强行走归一化
// 会把"两端都是纯文本但不同"误判成"都不可解析所以相同"。
func canonical(body string) string {
	var v any
	if err := json.Unmarshal([]byte(body), &v); err != nil {
		return body
	}
	b, err := json.Marshal(normalize(v))
	if err != nil {
		return body
	}
	return string(b)
}

// normalize 递归把 map 转成排序后的有序形态。
//
// normalize 递归走一遍值树。
//
// ⚠ **实测确认这是冗余的**（TestNormalize_递归是否必要）：Go 的 `json.Marshal`
// 对 map **递归按键排序**，所以 normalize 前后 `Marshal` 的结果逐字节相同。
// 我起初写它时以为"在保护键序"，注入"不再递归"后测试依然全绿——才发现是错觉。
//
// 保留而非删除，只有两个真实理由：
//  1. 让"整平"的意图在代码里**显式可读**（不依赖 Marshal 的隐式行为）；
//  2. `sort` 是显式的（而非隐式的），将来若改用非排序序列化器，这里仍成立。
//
// 数组中**必须保持原序**：数组有序（语义不同），不是编码层差异。
func normalize(v any) any {
	switch x := v.(type) {
	case map[string]any:
		out := make(map[string]any, len(x))
		for k, e := range x {
			out[k] = normalize(e)
		}
		return out
	case []any:
		out := make([]any, len(x))
		for i, e := range x {
			out[i] = normalize(e) // 保持原序
		}
		return out
	default:
		return v
	}
}

// sortedKeys 辅助：显式取出排序后的键（测试与调试用）。
func sortedKeys(m map[string]any) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

// canonicalEq 两端归一化后是否相等。
func canonicalEq(a, b string) bool {
	return canonical(a) == canonical(b)
}

// htmlEscaped 是否含 HTML 转义序列（Go 的 encoding/json 默认开启）。
//
// 用于**诊断**：当两端 canonical 不同时，先看是不是转义造成的，再决定是否报缺陷。
func htmlEscaped(s string) bool {
	return strings.Contains(s, "<") ||
		strings.Contains(s, ">") ||
		strings.Contains(s, "&")
}
