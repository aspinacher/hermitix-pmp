package encdec

import (
	"strings"
	"testing"
)

func TestSmartDecode_UTF8原样(t *testing.T) {
	in := []byte("中文日志：处理组 zip ✓")
	got := SmartDecode(in)
	if got != string(in) {
		t.Fatalf("合法 UTF-8 应原样返回，得到 %q", got)
	}
	if strings.Contains(got, "[解码") {
		t.Fatalf("合法 UTF-8 不该带降级标注，得到 %q", got)
	}
}

func TestSmartDecode_非UTF8显式标注(t *testing.T) {
	// 构造一段非法 UTF-8（GBK 的"中"字节在 UTF-8 下非法）
	in := []byte{0xd6, 0xd0, 0xce, 0xc4, 'o', 'k'}
	got := SmartDecode(in)
	if !strings.HasPrefix(got, "[解码:replace]") {
		t.Fatalf("非法 UTF-8 必须带 [解码:replace] 标注（不静默），得到 %q", got)
	}
	if !strings.ContainsRune(got, '�') {
		t.Fatalf("非法字节应替换成 U+FFFD，得到 %q", got)
	}
}

func TestSmartDecode_空输入(t *testing.T) {
	if got := SmartDecode(nil); got != "" {
		t.Fatalf("nil 应返回空串，得到 %q", got)
	}
}

// 回归守卫：Python 侧 `_smart_decode` 曾因 `errors='replace'` 永不抛异常，
// 导致「UTF-8 失败回落 GBK」的判断从未生效、总是静默 replace。
// Go 版改成**显式标注**，这条测试钉住"标注必须出现"——谁把标注去掉就会红。
func TestSmartDecode_不得静默替换(t *testing.T) {
	bad := []byte{0xff, 0xfe, 0xfd}
	got := SmartDecode(bad)
	if got == string(bad) {
		t.Fatalf("坏字节不该原样通过（会把乱字洗成可读文本）：%q", got)
	}
	if !strings.Contains(got, "[解码:replace] ") {
		t.Fatalf("坏字节必须带显式标注，得到 %q", got)
	}
}

func TestPadRight_中文按rune计(t *testing.T) {
	// 中文若按字节补空格会算错位（一个汉字 3 字节）。
	got := PadRight("中文", 4)
	if len([]rune(got)) != 4 {
		t.Fatalf("PadRight 应按 rune 计，得到 %d rune", len([]rune(got)))
	}
	if got != "中文  " {
		t.Fatalf("PadRight(\"中文\",4) 应为 \"中文  \"，得到 %q", got)
	}
}

func TestGetenvBool(t *testing.T) {
	t.Setenv("HUTIL_B", "yes")
	if !GetenvBool("HUTIL_B", false) {
		t.Error("yes 应为真")
	}
	t.Setenv("HUTIL_B", "OFF")
	if GetenvBool("HUTIL_B", true) {
		t.Error("OFF 应为假")
	}
	if !GetenvBool("HUTIL_MISSING_KEY", true) {
		t.Error("未设置时应取默认值 true")
	}
}
