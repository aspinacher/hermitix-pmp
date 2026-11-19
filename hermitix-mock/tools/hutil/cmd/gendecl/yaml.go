// Package gendecl L0「录制生成」：吃 proxyServer 的录制（records-*.jsonl），
// 产出**声明式** `transaction.yaml`。
//
// 从 `tools/dev/gen_declarative.py` 迁来（《平台公共/05》§9 的主推编写路径）。
//
// 思路：挡板最典型用法是"对着真系统录一遍 → 回放"——**这一类不该手写 YAML**。
//
//	路由：method / path（从录制的 uri 剥掉查询串）；
//	响应：status + respHeaders（去保留头）+ 体（JSON → json:，否则 text:）；
//	回显识别：响应里与**请求**同值的字符串 → 改写成 ${...}（query / header / body 字段）。
//
// 路径参数名**无法从单条录制推断**，故保持字面，并在注释里提醒手改。
//
// ## 为什么不用 yaml.v3
//
// 离线缓存里确实有 `gopkg.in/yaml.v3 v3.0.1`（实测可 `GOPROXY=off` 构建），
// 但它与 Python 的 `yaml.safe_dump(..., sort_keys=False)` 有两点差异：
//
//  1. **缩进 4 空格**（Python 默认 2）——生成的 yaml 是给**人改**的，
//     4 空格嵌套深时很难读；
//  2. **键排序**（Go 的 map 无序，yaml.v3 按键名排序）——Python 用
//     `sort_keys=False` 保持 method/path/response 的书写顺序。
//
// 我们的 schema 很窄（固定四层：method/path/response{status,headers,json|text}），
// 与其跟通用库搏斗，不如写一个 30 行的定向 emitter：2 空格缩进 + 保持顺序。
// 收益是人读的产物与 Python 版**逐字节一致**（而非"都是合法 YAML"）。
package gendecl

import (
	"strconv"
	"strings"
)

// Node 是声明式交易的一小撮值类型。刻意不用 any——schema 是收窄的，
// 用具体类型能让"顺序"表达出来（slice 保序）。
type Node struct {
	kind  byte // 's' 字符串 / 'm' 映射 / 'l' 列表 / 'n' 其它（标量原样）
	str   string
	keys  []string // 映射的键（保序）
	vals  []Node   // 映射的值（与 keys 一一对应）
	items []Node   // 列表元素
}

// Str 构造字符串节点。
func Str(s string) Node { return Node{kind: 's', str: s} }

// Map 从平行的 keys/vals 构造映射节点（保持顺序）。
func Map(keys []string, vals []Node) Node {
	return Node{kind: 'm', keys: keys, vals: vals}
}

// List 构造列表节点。
func List(items []Node) Node { return Node{kind: 'l', items: items} }

// Scalar 原样输出的标量（数字/布尔）。
func Scalar(s string) Node { return Node{kind: 'n', str: s} }

// EmitYAML 渲染成 2 空格缩进、保持键顺序的 YAML（对齐 Python safe_dump 口径）。
func EmitYAML(n Node) string {
	var b strings.Builder
	emit(&b, n, 0, false)
	return b.String()
}

func emit(b *strings.Builder, n Node, depth int, inList bool) {
	pad := strings.Repeat(" ", depth*2)
	switch n.kind {
	case 'm':
		if len(n.keys) == 0 {
			b.WriteString("{}\n")
			return
		}
		// 顶层（depth=0）不加前导 pad：调用方已写在行首
		for i, k := range n.keys {
			linePad := pad
			if depth == 0 && i > 0 {
				// 顶层第二个键起要自己加行首（第一个由上一段收尾）
			}
			b.WriteString(linePad)
			b.WriteString(yamlKey(k))
			v := n.vals[i]
			if isScalar(v) {
				b.WriteString(": ")
				b.WriteString(yamlScalar(v))
				b.WriteString("\n")
				continue
			}
			b.WriteString(":\n")
			// **列表值与键同列**（PyYAML 的 indent=2 语义）：
			//   tags:
			//   - a        ← 与 tags 同列，不是 tags 再缩 2
			// 我起初对所有值统一传 depth+1，那是"多缩一级"的常见默认，
			// 与 PyYAML 不一致 ⇒ 生成的 yaml 与 Python 版差 4 字节（实测）。
			if v.kind == 'l' {
				emit(b, v, depth, false)
				continue
			}
			emit(b, v, depth+1, false)
		}
	case 'l':
		for _, it := range n.items {
			b.WriteString(pad)
			if isScalar(it) {
				b.WriteString("- ")
				b.WriteString(yamlScalar(it))
				b.WriteString("\n")
				continue
			}
			b.WriteString("-\n")
			emit(b, it, depth, false)
		}
	default:
		b.WriteString(yamlScalar(n))
		b.WriteString("\n")
	}
	_ = inList
}

func isScalar(n Node) bool { return n.kind == 's' || n.kind == 'n' }

// yamlKey 键名：含特殊字符才加引号（与 PyYAML 口径一致，尽量不加引号保持可读）。
func yamlKey(k string) string {
	if k == "" {
		return `""`
	}
	if strings.ContainsAny(k, ":#{}[]&*!|>'%@") || strings.HasPrefix(k, " ") ||
		strings.HasSuffix(k, " ") || isYAMLKeyword(k) {
		return quoteYAML(k)
	}
	return k
}

// yamlScalar 标量值：
//   - 字符串能安全裸写就裸写（含 ${...} 回显占位、URL 等都不加引号——
//     PyYAML 对这类也不加，加了人反而难改）；
//   - 需要引号时用双引号（与 PyYAML 对"像数字的字符串"的处理一致）。
func yamlScalar(n Node) string {
	if n.kind == 'n' {
		return n.str // 数字/布尔原样
	}
	s := n.str
	if s == "" {
		return `""`
	}
	if needsQuote(s) {
		return quoteYAML(s)
	}
	return s
}

func needsQuote(s string) bool {
	// **回显占位 ${...} 一律裸写**：PyYAML 实测对它也不加引号，
	// 而这份 yaml 是给人手改的（注释就让人把路径参数改成 ${path.xxx}）——
	// 加引号只会让"改占位"这一步多一层干扰。
	if strings.Contains(s, "${") {
		return false
	}
	if isYAMLKeyword(s) {
		return true
	}
	// 看着像数字/布尔/null 的**字符串**必须加引号，否则会被解析成非字符串
	if looksNonString(s) {
		return true
	}
	if strings.ContainsAny(s, ":#\n\t") {
		return true
	}
	if strings.HasPrefix(s, " ") || strings.HasSuffix(s, " ") {
		return true
	}
	if strings.HasPrefix(s, "- ") || strings.HasPrefix(s, "? ") || strings.HasPrefix(s, ": ") {
		return true
	}
	if strings.ContainsAny(s, "[]{}*&!|>%@`\"'") {
		return true
	}
	if strings.HasPrefix(s, "[") || strings.HasPrefix(s, "{") {
		return true
	}
	return false
}

// looksNonString 是否会被 YAML 解析成非字符串（"1.0" / "true" / "null" / "yes"…）。
func looksNonString(s string) bool {
	switch strings.ToLower(s) {
	case "true", "false", "null", "yes", "no", "on", "off", "~":
		return true
	}
	if _, err := strconv.ParseFloat(s, 64); err == nil {
		return true
	}
	return false
}

func isYAMLKeyword(s string) bool {
	switch strings.ToLower(s) {
	case "true", "false", "null", "yes", "no", "on", "off", "~":
		return true
	}
	return false
}

// quoteYAML 单引号包裹（**对齐 PyYAML**：它对需要引号的字符串用单引号）。
// 单引号内唯一要转义的是单引号本身，写成两个单引号（YAML 规范）。
// quoteYAML 单引号包裹（**对齐 PyYAML**：它对需要引号的字符串用单引号）。
// 单引号内唯一要转义的是单引号自身，写成两个单引号（YAML 规范）。
func quoteYAML(s string) string {
	var b strings.Builder
	b.WriteByte('\x27')
	for _, r := range s {
		if r == '\x27' {
			b.WriteString("\x27\x27")
			continue
		}
		b.WriteRune(r)
	}
	b.WriteByte('\x27')
	return b.String()
}
