// Package encdec 集中「编码处理」两件事：
//  1. SmartDecode：子进程输出的宽松解码（UTF-8 严格判定，失败显式标注 replace）；
//  2. SetupUTF8Env：让 Go 侧对 stdio 的读写都是 UTF-8。
//
// 第 1 条是从 Python `_smart_decode` 改来的，**其中的坑必须一起改**：
// Python 版 `bytes.decode(enc, errors='replace')` 在一个循环里永不抛
// UnicodeDecodeError，于是「UTF-8 失败就回落」这个判断从来没生效过、
// 实际总是走 replace。Go 版因此**只做 UTF-8 严格判定**，失败则标注
// [解码:replace] 让调用方看见——见 decoder.go 里"为什么不支持 GBK"的说明。
package encdec

import (
	"bytes"
	"fmt"
	"os"
	"strings"
	"unicode/utf8"
)

// SmartDecode 宽松解码子进程输出。
//
// UTF-8 合法 → 原样返回；否则 → 返回带 [解码:replace] 标注的替换版
// （非法字节换成 U+FFFD），**不静默**：调用方打印时能看出"这段输出不是 UTF-8"。
func SmartDecode(raw []byte) string {
	if len(raw) == 0 {
		return ""
	}
	if utf8.Valid(raw) {
		return string(raw)
	}
	return "[解码:replace] " + strings.ToValidUTF8(string(raw), "�")
}

// decodeAs 用 UTF-8 严格解码：成功返回 (文本, true)，失败返回 ("", false)。
// 保留此入口是为了让"严格解码"在调用点显式发生，而不是散在各处的 utf8.Valid。
func decodeAs(raw []byte) (string, bool) {
	if utf8.Valid(raw) {
		return string(raw), true
	}
	return "", false
}

// HasInvalidUTF8 是否含非法 UTF-8 序列（供调用方决定要不要显式失败）。
func HasInvalidUTF8(b []byte) bool { return !utf8.Valid(b) }

// Repeat 复用 Python 的 "字符 * n"。
func Repeat(s string, n int) string {
	if n <= 0 {
		return ""
	}
	return strings.Repeat(s, n)
}

// PadRight 右侧补空格到宽度（按 rune 计，中文不会按字节算错位）。
func PadRight(s string, width int) string {
	n := len([]rune(s))
	if n >= width {
		return s
	}
	return s + Repeat(" ", width-n)
}

// QuoteForLog 给日志里的路径/参数加引号，空值显式可见（比 %q 更易读中文）。
func QuoteForLog(s string) string {
	if s == "" {
		return `""`
	}
	need := strings.ContainsAny(s, " \t\n\r")
	if !need {
		return s
	}
	return `"` + s + `"`
}

// Indent 给多行文本每行加前缀（渲染子命令用法/错误说明时用）。
func Indent(text, prefix string) string {
	if text == "" {
		return ""
	}
	lines := strings.Split(strings.TrimRight(text, "\n"), "\n")
	for i, l := range lines {
		lines[i] = prefix + l
	}
	return strings.Join(lines, "\n") + "\n"
}

// TrimRight 去掉尾部字符（封装 strings.TrimRight，减少 import 面）。
func TrimRight(s, cut string) string { return strings.TrimRight(s, cut) }

// BytesContains 等价于 Python 的 `x in bytes`，读代码时更直观。
func BytesContains(b []byte, sub string) bool { return bytes.Contains(b, []byte(sub)) }

// Sprint 小型 fmt.Sprint 封装，避免每个文件都 import fmt。
func Sprint(a ...any) string { return fmt.Sprint(a...) }

// GetenvBool 解析环境变量布尔值（"1"/"true"/"yes"/"on" 为真，大小写不敏感）。
// 空串或无法识别时返回默认值——与 Python 侧的宽松布尔解析同口径。
func GetenvBool(name string, def bool) bool {
	v := strings.TrimSpace(os.Getenv(name))
	if v == "" {
		return def
	}
	switch strings.ToLower(v) {
	case "1", "true", "yes", "on":
		return true
	case "0", "false", "no", "off":
		return false
	}
	return def
}
