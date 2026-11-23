package tasks

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 09 号 §三 gate 8 / gate 9（2026-11-24 落地）的**判据**自测。
//
// 这些是判据不是实现细节：判据错了会漏报（自造状态词没拦住、册变更没提醒）
// 或多报（把统计行、生命周期矩阵行误当 FP 行，噪声淹没真问题），故必须钉住。

// TestFpStatusEnumProblems 状态列七枚举的抓与放。
func TestFpStatusEnumProblems(t *testing.T) {
	header := "| FP | 功能点 | 状态 | 设计/证据 |\n|---|---|---|---|\n"
	cases := []struct {
		name  string
		row   string
		valid bool
	}{
		{"四态之一", "| K-01 | 认证 | ✅ | 实现 |", true},
		{"进行中", "| K-01 | 认证 | 🔨 | 实施 |", true},
		{"已设计待实施", "| K-01 | 认证 | 📐 | 方案在册 |", true},
		{"待设计", "| K-01 | 认证 | ⬜ | 仅登记 |", true},
		{"不立项", "| K-01 | 认证 | 不立项 | 裁决在册 |", true},
		{"暂停", "| K-01 | 认证 | 暂停 | 用户指令 |", true},
		{"待确认", "| K-01 | 认证 | 待确认 | 等用户 |", true},
		{"加粗", "| K-01 | 认证 | **✅** | 实现 |", true},
		{"括号注释", "| K-01 | 认证 | 🔨（后端 ✅ 页面缺） | 实施 |", true},
		{"乱值", "| K-01 | 认证 | 进行中 | 实现 |", false},
		{"自造词", "| K-01 | 认证 | ✅已完成 | 实现 |", false},
		{"空状态", "| K-01 | 认证 |  | 实现 |", false},
		{"枚举加后缀文字", "| K-01 | 认证 | ✅ 实现+冒烟 | 实现 |", false},
	}
	for _, c := range cases {
		got := fpStatusEnumProblems("test/01_功能点清单.md", "# 册\n\n"+header+c.row+"\n")
		if c.valid && len(got) != 0 {
			t.Errorf("%s：合法状态被误报：%v", c.name, got)
		}
		if !c.valid && len(got) == 0 {
			t.Errorf("%s：非法状态没抓到（护栏形同虚设）", c.name)
		}
	}
}

// TestFpStatusEnumSkipsNonFpRows 统计行 / 生命周期矩阵行不能被误当 FP 行校验。
func TestFpStatusEnumSkipsNonFpRows(t *testing.T) {
	text := strings.Join([]string{
		"# 总览",
		"",
		"## 生命周期矩阵",
		"",
		"| 阶段 | 管理功能（现状） | 工具支持（现状） |",
		"|---|---|---|",
		"| 立项/合同 | LC-01 立项 ✅ · LC-02 🔨 | 初始化 ✅ |",
		"",
		"## 统计",
		"",
		"| 状态 | 数量 |",
		"|---|---|",
		"| ✅ 已完成 | 57 |",
		"| 🔨 进行中 | 3 |",
	}, "\n")
	if got := fpStatusEnumProblems("00_功能点总览.md", text); len(got) != 0 {
		t.Fatalf("非 FP 行被误报：%v", got)
	}
}

// TestFpStatusEnumNeedsTable 表头后没有分隔行的不算表格（正文文字含「状态」不误报）。
func TestFpStatusEnumNeedsTable(t *testing.T) {
	text := "# 册\n\n| FP | 功能点 | 状态 | 设计/证据 |（这行是正文引用，不是表格）\n"
	if got := fpStatusEnumProblems("x.md", text); len(got) != 0 {
		t.Fatalf("正文引用被误当表格：%v", got)
	}
}

// TestParseChangeRecordToday 17 号当日行的解析。
func TestParseChangeRecordToday(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "17_设计册变更记录.md")
	content := strings.Join([]string{
		"# 17 · 设计册变更记录",
		"",
		"> 说明文字：2026-11-24 不是表格行。",
		"",
		"| 日期 | 册 | 变更 | 理由 | 提交 |",
		"|---|---|---|---|---|",
		"| 2026-11-24 | lifecycle/04_发布计划 | 交付 | 随 FP 交付反提 | 本轮 |",
		"| 2026-11-24 | 00_功能点总览 + 02~11 十册 | 对账 | 全景梳理 | 47c8 |",
		"| 2026-11-23 | kernel/22_提示文本 | 交付 | 上一天的行 | 本轮 |",
	}, "\n")
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatalf("写临时 17 号失败：%v", err)
	}
	books, ok := changeRecordTodayBooks(path, "2026-11-24")
	if !ok {
		t.Fatal("17 号存在却报缺")
	}
	if len(books) != 2 {
		t.Fatalf("当日行应 2 条，实际 %d：%v", len(books), books)
	}
	if books[0] != "lifecycle/04_发布计划" || books[1] != "00_功能点总览 + 02~11 十册" {
		t.Fatalf("册列解析错：%v", books)
	}
	// 上一天查不到当日行
	if books2, _ := changeRecordTodayBooks(path, "2026-11-25"); len(books2) != 0 {
		t.Fatalf("非当日不应有行：%v", books2)
	}
	// 缺文件
	if _, ok := changeRecordTodayBooks(filepath.Join(dir, "不存在.md"), "2026-11-24"); ok {
		t.Fatal("缺 17 号应回 false")
	}
}

// TestChangeRecordCovers 登记写法的宽严口径。
func TestChangeRecordCovers(t *testing.T) {
	books := []string{
		"docs 全局（目录重构，非设计册变更）",
		"08_功能设计/01_全局方案设计总纲 + 02~11 十册分域细化设计",
		"lifecycle/04_发布计划与上线检查单",
		"00_功能点总览",
	}
	cases := []struct {
		book string
		want bool
	}{
		{"00_功能点总览", true},
		{"lifecycle/04_发布计划与上线检查单", true},
		{"01_全局方案设计总纲", true},
		{"kernel/22_提示文本可配置设计", false},
		{"kernel/04_页面设计", false},
	}
	for _, c := range cases {
		if got := changeRecordCovers(books, c.book); got != c.want {
			t.Errorf("changeRecordCovers(%q)=%v，要 %v", c.book, got, c.want)
		}
	}
}

// TestChangedMdUnderParsesZOutput -z 输出的解析（NUL 分隔 + 前缀剥离）。
func TestChangedMdUnderParsesZOutput(t *testing.T) {
	// 不真跑 git：直接验证 absorb 的行为等价物——TrimPrefix + NUL 切分
	out := "hermitix-orbit/docs/08_功能设计/a.md\x00hermitix-orbit/docs/08_功能设计/b.md\x00"
	prefix := "hermitix-orbit/"
	changed := map[string]bool{}
	for _, p := range strings.Split(out, "\x00") {
		p = strings.TrimPrefix(strings.TrimSpace(p), prefix)
		if p != "" {
			changed[p] = true
		}
	}
	if !changed["docs/08_功能设计/a.md"] || !changed["docs/08_功能设计/b.md"] || len(changed) != 2 {
		t.Fatalf("-z 解析错：%v", changed)
	}
}

// TestFpStatusWord 状态词提取：去加粗、去括号注释。
func TestFpStatusWord(t *testing.T) {
	cases := map[string]string{
		"✅":           "✅",
		" **🔨** ":     "🔨",
		"🔨（后端 ✅ 页面缺）": "🔨",
		"待确认":         "待确认",
		"":            "",
		"（纯注释）":       "",
	}
	for in, want := range cases {
		if got := fpStatusWord(in); got != want {
			t.Errorf("fpStatusWord(%q)=%q，要 %q", in, got, want)
		}
	}
}
