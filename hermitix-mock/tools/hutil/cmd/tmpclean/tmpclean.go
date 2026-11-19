// Package tmpclean `.tmp/` 清理助手：把"临时产物"真的当临时的，别堆成垃圾场。
//
// 从 `tools/dev/tmp_clean.py` 迁来。
//
// ## 为什么要有这个
//
// `.tmp/` 的约定是「昂贵命令输出落此、之后读文件分析」——**落盘是为了读，不是为了攒**。
// 缺少清理机制时它只会单调增长：本次整理时实测到 282 项 / 71M，其中
//   - 49 个 `msg-*.txt` 提交信息（内容早已进了 git 历史，留着纯属重复）；
//   - 15 份 `teethN.log`、9 份 `invN.log`……同前缀编号迭代日志（每轮只有末轮有意义）；
//   - 21 个 10 月的老日志（三周前的排查证据，早已无用）。
//
// ## 做什么 / 不做什么
//
// 做：按「年龄」删（默认 7 天，--days N 可调），并打印将删清单与 reclaimed 空间。
// 不做的：**不按前缀猜语义**（`teeth*.log` 删哪些是判断，不是规则）；不碰
// `lang-check/`、`verify-*.log` 这类"最近一次校验证据"以外的任何子目录内容。
//
// 用法：
//
//	tmpclean            # 预演：只列不删
//	tmpclean --apply    # 真删（默认 7 天前）
//	tmpclean --apply --days 3
//	tmpclean --list     # 看现状（按日期分布）
package tmpclean

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix/hutil/internal/paths"
)

// tmpDir 清理目标。**做成变量而非直接读 tmpDir**：测试要能指向临时目录，
// 否则跑一次 Run() 就会动到真实 .tmp/——那既危险（误删真实证据）也不 hermetic。
// 默认值就是仓库的 .tmp。
var tmpDir = paths.TmpDir

// Run 入口。
func Run(args []string) int {
	dryRun := true // 缺省只预演（安全默认：删文件必须先看清）
	days := 7
	listOnly := false

	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "--apply":
			dryRun = false
		case a == "--list":
			listOnly = true
		case a == "--days":
			if i+1 >= len(args) {
				fmt.Fprintln(os.Stderr, "--days 需要一个整数参数")
				return 2
			}
			n, err := atoiPos(args[i+1])
			if err != nil {
				fmt.Fprintf(os.Stderr, "--days 参数不是整数: %s\n", args[i+1])
				return 2
			}
			days = n
			i++
		case strings.HasPrefix(a, "--days="):
			n, err := atoiPos(strings.TrimPrefix(a, "--days="))
			if err != nil {
				fmt.Fprintf(os.Stderr, "--days 参数不是整数: %s\n", a)
				return 2
			}
			days = n
		case a == "-h" || a == "--help":
			usage()
			return 0
		default:
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		}
	}

	// **必须挡掉 --days 0 / 负数**：删"今天"没有意义，且把刚落的证据删掉更危险
	// （`.tmp/` 的约定是"落盘供读"，刚落地的正是要读的那批）。
	if days < 1 {
		fmt.Println("--days 至少为 1（删「今天」没有意义，也更危险）")
		return 2
	}

	if listOnly {
		return list()
	}
	return clean(days, dryRun)
}

func usage() {
	fmt.Println("用法: hutil tmpclean [--list] [--apply] [--days N]")
	fmt.Println()
	fmt.Println("  (无参数)    预演：只列不删（默认 7 天前）")
	fmt.Println("  --list      按日期分布看现状——先看清再决定删什么")
	fmt.Println("  --apply     真删")
	fmt.Println("  --days N    删除多少天前的产物（默认 7；至少为 1）")
	fmt.Println()
	fmt.Println("刻意不做：不按前缀猜语义（teeth*.log 删哪些是判断，不是规则）；")
	fmt.Println("          lang-check/、verify-*.log 这类校验证据按年龄自然淘汰，不特判。")
}

// list 按日期分布看现状。
func list() int {
	if !isDir(tmpDir) {
		fmt.Printf(".tmp 不存在: %s\n", tmpDir)
		return 0
	}

	entries, err := os.ReadDir(tmpDir)
	if err != nil {
		fmt.Fprintf(os.Stderr, "读 .tmp 失败: %v\n", err)
		return 1
	}

	type bucket struct {
		key   string
		items []string
	}
	buckets := map[string]*bucket{}
	var order []string
	total := 0
	for _, e := range entries {
		p := filepath.Join(tmpDir, e.Name())
		sz := sizeOf(p)
		total += sz
		d := ageDays(p)
		key := "今天"
		if d >= 30 {
			key = "30 天前以前"
		} else if d >= 1 {
			key = fmt.Sprintf("%d 天前", int(d))
		}
		b, ok := buckets[key]
		if !ok {
			b = &bucket{key: key}
			buckets[key] = b
			order = append(order, key)
		}
		b.items = append(b.items, fmt.Sprintf("%s（%s）", e.Name(), human(sz)))
	}

	// 排序：今天在最前，然后"最近的天数"在前。
	sort.Slice(order, func(i, j int) bool {
		a, b := order[i], order[j]
		if a == "今天" {
			return true
		}
		if b == "今天" {
			return false
		}
		if a == "30 天前以前" {
			return false
		}
		if b == "30 天前以前" {
			return true
		}
		return daysOf(a) < daysOf(b)
	})

	fmt.Printf(".tmp 共 %s，%d 项\n", human(total), len(entries))
	for _, k := range order {
		b := buckets[k]
		fmt.Printf("\n  %s（%d 项）:\n", k, len(b.items))
		for i, it := range b.items {
			if i >= 12 {
				fmt.Printf("    ……另 %d 项\n", len(b.items)-12)
				break
			}
			fmt.Printf("    %s\n", it)
		}
	}
	fmt.Println("\n预演删除: hutil tmpclean --apply")
	return 0
}

// clean 按年龄删。dryRun=true 时只列不删。
func clean(days int, dryRun bool) int {
	if !isDir(tmpDir) {
		fmt.Printf(".tmp 不存在: %s\n", tmpDir)
		return 0
	}
	entries, err := os.ReadDir(tmpDir)
	if err != nil {
		fmt.Fprintf(os.Stderr, "读 .tmp 失败: %v\n", err)
		return 1
	}

	type victim struct {
		path string
		name string
		age  int
	}
	var stale []victim
	reclaim := 0
	for _, e := range entries {
		p := filepath.Join(tmpDir, e.Name())
		d := ageDays(p)
		if d < float64(days) {
			continue
		}
		sz := sizeOf(p)
		reclaim += sz
		stale = append(stale, victim{p, e.Name(), int(d)})
	}

	if len(stale) == 0 {
		fmt.Printf("没有 %d 天前的产物（.tmp 现在是干净的）\n", days)
		return 0
	}
	sort.Slice(stale, func(i, j int) bool { return stale[i].name < stale[j].name })

	verb := "预演删"
	if !dryRun {
		verb = "将删"
	}
	fmt.Printf("%s %d 项、%s：\n", verb, len(stale), human(reclaim))
	for _, v := range stale {
		mark := "  "
		if !dryRun {
			mark = "rm"
		}
		fmt.Printf("  %s %s（%d 天前）\n", mark, v.name, v.age)
	}

	if dryRun {
		fmt.Println("\n这是预演。真删加 --apply")
		return 0
	}

	failed := 0
	for _, v := range stale {
		if err := removeAll(v.path); err != nil {
			// 删不掉不中断（可能被占用）——下轮再来。
			// **不 raise**：清理是维护动作，一个文件占着不该让整轮失败。
			fmt.Printf("  跳过 %s: %v\n", v.name, err)
			failed++
		}
	}
	left := 0
	if rem, err := os.ReadDir(tmpDir); err == nil {
		for _, e := range rem {
			left += sizeOf(filepath.Join(tmpDir, e.Name()))
		}
	}
	fmt.Printf("\n已删 %d 项，释放 %s；.tmp 剩 %s\n", len(stale)-failed, human(reclaim), human(left))
	if failed == len(stale) {
		return 1 // 全失败才算失败：部分删不掉是常态（占用），别误报
	}
	return 0
}
