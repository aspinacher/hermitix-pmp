// Package cov 覆盖率汇总：读 jacoco.csv，按类列出未覆盖的行/分支。
//
// 从 `tools/cov.py` 迁来。**排序与列宽口径保持一致**——它回答的是
// "哪些类的分支没覆盖"，顺序变了人会先看错目标。
//
// 用法:
//
//	cov                     # 只列含未覆盖代码的类（按分支/行未覆盖数降序）
//	cov --all               # 连 100% 覆盖的类一起列
//	cov <关键字>            # 只列类名含该关键字的
//
// 前置：先跑 build test 或 build coverage 生成报告。
package cov

import (
	"encoding/csv"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"

	"hermitix/hutil/internal/paths"
)

// CSV 路径：target/site/jacoco/jacoco.csv
var csvPath = filepath.Join(paths.TargetDir, "site", "jacoco", "jacoco.csv")

// 统计键（与 jacoco.csv 的列名一致）。
var statKeys = []string{
	"INSTRUCTION_MISSED", "INSTRUCTION_COVERED",
	"BRANCH_MISSED", "BRANCH_COVERED",
	"LINE_MISSED", "LINE_COVERED",
	"METHOD_MISSED", "METHOD_COVERED",
}

// Run 入口。
//
// **`-h/--help` 要单独认**：与其余 18 个子命令一致。漏了它，`hutil cov --help`
// 会掉进「未知选项」分支（exit 2）——删除 Python 后的全子命令巡检揪出了这处。
func Run(args []string) int {
	showAll := false
	keyword := ""
	for _, a := range args {
		switch {
		case a == "-h" || a == "--help":
			usage()
			return 0
		case a == "--all":
			showAll = true
		case strings.HasPrefix(a, "-"):
			fmt.Fprintf(os.Stderr, "未知选项: %s\n", a)
			usage()
			return 2
		default:
			keyword = strings.ToLower(a)
		}
	}

	if _, err := os.Stat(csvPath); err != nil {
		fmt.Printf("未找到覆盖率报告: %s\n", csvPath)
		fmt.Println("请先运行:  build coverage")
		return 1
	}

	f, err := os.Open(csvPath)
	if err != nil {
		fmt.Fprintf(os.Stderr, "读取覆盖率报告失败: %v\n", err)
		return 1
	}
	defer f.Close()

	// jacoco.csv 可能带 UTF-8 BOM；csv.Reader 不处理，会在第一个列名残留该字符（处理见 readAll）。
	rows, err := readAll(f)
	if err != nil {
		fmt.Fprintf(os.Stderr, "解析覆盖率报告失败: %v\n", err)
		return 1
	}

	totals := map[string]int{}
	for _, r := range rows {
		for _, k := range statKeys {
			totals[k] += atoi(r[k])
		}
	}

	fmt.Println("== 总量 ==")
	fmt.Printf("  指令 %s   分支 %s   行 %s   方法 %s\n\n",
		pct(totals["INSTRUCTION_MISSED"], totals["INSTRUCTION_COVERED"]),
		pct(totals["BRANCH_MISSED"], totals["BRANCH_COVERED"]),
		pct(totals["LINE_MISSED"], totals["LINE_COVERED"]),
		pct(totals["METHOD_MISSED"], totals["METHOD_COVERED"]))

	// 过滤：关键字 > --all > 只列有未覆盖的
	filtered := rows
	switch {
	case keyword != "":
		keep := make([]map[string]string, 0, len(rows))
		for _, r := range rows {
			if strings.Contains(strings.ToLower(r["CLASS"]), keyword) {
				keep = append(keep, r)
			}
		}
		filtered = keep
	case !showAll:
		keep := make([]map[string]string, 0, len(rows))
		for _, r := range rows {
			if atoi(r["LINE_MISSED"]) > 0 || atoi(r["BRANCH_MISSED"]) > 0 {
				keep = append(keep, r)
			}
		}
		filtered = keep
	}

	// 排序：分支未覆盖 ↓、行未覆盖 ↓、指令未覆盖 ↓（与 Python 版一致）
	sort.SliceStable(filtered, func(i, j int) bool {
		a, b := filtered[i], filtered[j]
		if d := atoi(b["BRANCH_MISSED"]) - atoi(a["BRANCH_MISSED"]); d != 0 {
			return d < 0
		}
		if d := atoi(b["LINE_MISSED"]) - atoi(a["LINE_MISSED"]); d != 0 {
			return d < 0
		}
		return atoi(b["INSTRUCTION_MISSED"])-atoi(a["INSTRUCTION_MISSED"]) < 0
	})

	// 列宽按 **rune** 计：类名含中文/全角时不按字节算，否则表格会错位。
	fmt.Printf("%-46s %12s %12s %12s\n", "CLASS", "行 未/总", "分支 未/总", "方法 未/总")
	for _, r := range filtered {
		lm, lc := atoi(r["LINE_MISSED"]), atoi(r["LINE_COVERED"])
		bm, bc := atoi(r["BRANCH_MISSED"]), atoi(r["BRANCH_COVERED"])
		mm, mc := atoi(r["METHOD_MISSED"]), atoi(r["METHOD_COVERED"])
		fmt.Printf("%-46s %5d/%-6d %5d/%-6d %5d/%-6d\n",
			padClass(r["CLASS"]), lm, lm+lc, bm, bm+bc, mm, mm+mc)
	}
	return 0
}

// readAll 读全部行（去掉表头），并把列名 trim 一份应对前导空白。
func readAll(f *os.File) ([]map[string]string, error) {
	cr := csv.NewReader(f)
	cr.FieldsPerRecord = -1 // jacoco.csv 列数固定，但不为列数差异报错
	cr.LazyQuotes = true    // 类名/包名理论上无引号问题，宽松点更稳
	all, err := cr.ReadAll()
	if err != nil {
		return nil, err
	}
	if len(all) == 0 {
		return nil, fmt.Errorf("空文件")
	}
	// **剥 UTF-8 BOM**：Windows 上部分工具导出的 csv 会带 EF BB BF，不剥的话
	// 第一个列名变成 "\ufeffGROUP"，之后按名取值全落空（表现是"报告读出来了
	// 但所有数字都是 0"，比读不到来更难查）。
	// 只对表头第一列做——数据体里的 U+FEFF 是内容，不是编码标记。
	// 用 \ufeff 转义而非字面量：Go **不允许**字符串中部出现字面 BOM（编译报错）。
	const bom = "\ufeff"
	raw0 := all[0][0]
	header := make([]string, len(all[0]))
	header[0] = strings.TrimPrefix(strings.TrimSpace(raw0), bom)
	for i := 1; i < len(all[0]); i++ {
		header[i] = strings.TrimSpace(all[0][i])
	}
	out := make([]map[string]string, 0, len(all)-1)
	for _, rec := range all[1:] {
		m := make(map[string]string, len(header))
		for i, h := range header {
			if i < len(rec) {
				m[h] = strings.TrimSpace(rec[i])
			}
		}
		out = append(out, m)
	}
	return out, nil
}

// atoi 宽松转 int：空/非数字当 0（Python 版的 _i 同口径——分母为 0 时显示 n/a，别崩）。
func atoi(s string) int {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil {
		return 0
	}
	return n
}

// pct 百分比；总数 0 时给 "  n/a"（对齐 Python 的 5.1f 宽度）。
func pct(missed, covered int) string {
	total := missed + covered
	if total == 0 {
		return "  n/a"
	}
	return fmt.Sprintf("%5.1f%%", 100.0*float64(covered)/float64(total))
}

// padClass 类名按 rune 补到 46 宽（%s 的 -46 是按字节，中文会算错位）。
func padClass(s string) string {
	n := len([]rune(s))
	if n >= 46 {
		return s
	}
	return s + strings.Repeat(" ", 46-n)
}

func usage() {
	fmt.Println("用法: hutil cov [--all] [关键字]")
	fmt.Println()
	fmt.Println("  (无参数)    只列含未覆盖行/分支的类")
	fmt.Println("  --all       连 100% 覆盖的类一起列")
	fmt.Println("  <关键字>    只列类名含该关键字的（忽略大小写）")
	fmt.Println()
	fmt.Println("前置: 先跑 build test 或 build coverage")
}
