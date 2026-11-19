package cmdutil

import "strings"

// displayWidth 估算字符串的终端显示宽:东亚全角字符按 2,其余按 1。
// 标准库 text/tabwriter 按 rune 数对齐,中文会错位,所以自己算宽再补空格。
func displayWidth(s string) int {
	w := 0
	for _, r := range s {
		switch {
		case r == 0x2329 || r == 0x232A,
			r >= 0x1100 && r <= 0x115F,                // Hangul Jamo
			r >= 0x2E80 && r <= 0xA4CF && r != 0x303F, // CJK 部首/符号/汉字
			r >= 0xAC00 && r <= 0xD7A3,                // Hangul 音节
			r >= 0xF900 && r <= 0xFAFF,                // CJK 兼容表意
			r >= 0xFE30 && r <= 0xFE6F,                // CJK 兼容形式
			r >= 0xFF00 && r <= 0xFF60,                // 全角 ASCII/标点
			r >= 0xFFE0 && r <= 0xFFE6,                // 全角符号
			r >= 0x1F300 && r <= 0x1F64F,              // emoji 表情
			r >= 0x1F900 && r <= 0x1F9FF:              // emoji 补充
			w += 2
		default:
			w += 1
		}
	}
	return w
}

// padCell 把 s 右侧补空格到显示宽 width;超宽原样返回。
func padCell(s string, width int) string {
	d := displayWidth(s)
	if d >= width {
		return s
	}
	return s + strings.Repeat(" ", width-d)
}
