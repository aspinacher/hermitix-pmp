package cov

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// BOM ESC 是 UTF-8 BOM 的 Go 转义写法。
//
// 为什么不能写字面量：U+FEFF 出现在 Go 源文件字符串**中部**会直接编译失败
// （illegal byte order mark），只能写成 "\ufeff"。
const bomESC = "\ufeff"

// 造一份最小 jacoco.csv 给解析用。
func writeCSV(t *testing.T, body string) string {
	t.Helper()
	dir := t.TempDir()
	p := filepath.Join(dir, "jacoco.csv")
	if err := os.WriteFile(p, []byte(body), 0o644); err != nil {
		t.Fatalf("写临时 csv 失败: %v", err)
	}
	return p
}

const csvSample = "GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED,METHOD_MISSED,METHOD_COVERED\n" +
	"g,p,Alpha,10,90,2,8,1,9,0,3\n" +
	"g,p,Beta,0,50,0,4,0,10,0,2\n"

func TestReadAll_列名与行数(t *testing.T) {
	rows, err := readAll(mustOpen(t, writeCSV(t, csvSample)))
	if err != nil {
		t.Fatalf("readAll 失败: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("应有 2 行数据，得到 %d", len(rows))
	}
	if rows[0]["CLASS"] != "Alpha" {
		t.Fatalf("第一行 CLASS 应为 Alpha，得到 %q", rows[0]["CLASS"])
	}
	if atoi(rows[0]["BRANCH_MISSED"]) != 2 {
		t.Fatalf("Alpha 的 BRANCH_MISSED 应为 2，得到 %d", atoi(rows[0]["BRANCH_MISSED"]))
	}
}

// TestReadAll_剥掉BOM 是**回归守卫**：jacoco.csv 可能带 UTF-8 BOM
// （Windows 上部分工具导出时会加）。不剥的话第一个列名会变成 BOM+GROUP，
// 之后所有按列名取值全落空——症状是"报告成功读出来了，但每个数字都是 0"，
// 比"读不到报告"更难查。故这条测试必须**真的构造带 BOM 的输入**。
func TestReadAll_剥掉BOM(t *testing.T) {
	body := bomESC + csvSample
	rows, err := readAll(mustOpen(t, writeCSV(t, body)))
	if err != nil {
		t.Fatalf("readAll 失败: %v", err)
	}
	if rows[0]["CLASS"] != "Alpha" {
		t.Fatalf("带 BOM 时 CLASS 仍应解析为 Alpha，得到 %q", rows[0]["CLASS"])
	}
	// 反向断言：带 BOM 的键名**不该**存在。若存在说明没剥干净。
	if _, bad := rows[0][bomESC+"CLASS"]; bad {
		t.Fatal("CLASS 键名仍带 BOM：没剥干净会让按列名取值全落空")
	}
	// GROUP 是 csv 的第一列——BOM 正是粘在它身上，顺带确认它也干净。
	if _, bad := rows[0][bomESC+"GROUP"]; bad {
		t.Fatal("GROUP 键名仍带 BOM（BOM 落在第一列上）")
	}
	if rows[0]["GROUP"] != "g" {
		t.Fatalf("GROUP 应为 g，得到 %q", rows[0]["GROUP"])
	}
}

func TestPct(t *testing.T) {
	cases := []struct {
		m, c int
		want string
	}{
		{2, 8, " 80.0%"},
		{0, 100, "100.0%"},
		{0, 0, "  n/a"}, // 分母 0 必须给 n/a，不能除零崩
	}
	for _, tc := range cases {
		if got := pct(tc.m, tc.c); got != tc.want {
			t.Errorf("pct(%d,%d) = %q，期望 %q", tc.m, tc.c, got, tc.want)
		}
	}
}

func TestAtoi_宽松(t *testing.T) {
	cases := map[string]int{"": 0, "abc": 0, " 42 ": 42, "0": 0, "-1": -1}
	for in, want := range cases {
		if got := atoi(in); got != want {
			t.Errorf("atoi(%q) = %d，期望 %d", in, got, want)
		}
	}
}

// TestPadClass_按rune 是回归守卫：类名按 **rune** 补空格。
// 若用 %-46s（按字节），中文/全角类名会把表格列算错位。
func TestPadClass_按rune(t *testing.T) {
	if n := len([]rune(padClass("短名"))); n != 46 {
		t.Fatalf("padClass 后 rune 数应为 46，得到 %d", n)
	}
	long := strings.Repeat("x", 60)
	if padClass(long) != long {
		t.Fatal("超长类名不该被截断或补空格")
	}
}

func TestRun_缺报告给引导(t *testing.T) {
	// 把 csvPath 指到不存在的路径：应**不崩**、退 1、并提示前置命令。
	old := csvPath
	csvPath = filepath.Join(t.TempDir(), "nope.csv")
	defer func() { csvPath = old }()

	if rc := Run(nil); rc != 1 {
		t.Fatalf("缺报告应返回 1，得到 %d", rc)
	}
}

func TestRun_未知选项(t *testing.T) {
	if rc := Run([]string{"--nope"}); rc != 2 {
		t.Fatalf("未知选项应返回 2，得到 %d", rc)
	}
}

func mustOpen(t *testing.T, p string) *os.File {
	t.Helper()
	f, err := os.Open(p)
	if err != nil {
		t.Fatalf("打开 %s 失败: %v", p, err)
	}
	t.Cleanup(func() { _ = f.Close() })
	return f
}
