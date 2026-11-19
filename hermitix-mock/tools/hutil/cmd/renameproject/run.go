package renameproject

import (
	"fmt"
	"os"
	"sort"
)

// Run 入口。**默认 --dry-run**（只报告、不动一个字节），见 renameproject.go 包注释。
//
// 典型用法（新项目名 hermitix-mock、包 com.bb_docs.hermitix）：
//
//	hutil rename hermitix-mock --pkg com.bb_docs.hermitix            # 干跑
//	hutil rename hermitix-mock --pkg com.bb_docs.hermitix --apply    # 真改
func Run(args []string) int {
	var (
		write   bool
		report  bool
		newName string
		newPkg  string
		oldSlug string
	)

	for i := 0; i < len(args); i++ {
		arg := args[i]
		switch {
		case arg == "--apply" || arg == "--write":
			write = true
		case arg == "--dry-run":
			write = false
		case arg == "--report":
			report = true
		case arg == "-h" || arg == "--help":
			usage()
			return 0
		case arg == "--pkg" || hasPrefix(arg, "--pkg="):
			v, ok := flagValue(arg, "--pkg", args, &i)
			if !ok {
				usage()
				return 2
			}
			newPkg = v
		case arg == "--old" || hasPrefix(arg, "--old="):
			v, ok := flagValue(arg, "--old", args, &i)
			if !ok {
				usage()
				return 2
			}
			oldSlug = v
		case hasPrefix(arg, "--"):
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", arg)
			usage()
			return 2
		case newName == "":
			newName = arg
		default:
			fmt.Fprintf(os.Stderr, "只能给一个新项目名（已给 %q，又来 %q）\n\n", newName, arg)
			usage()
			return 2
		}
	}
	if newName == "" {
		fmt.Fprintln(os.Stderr, "缺少新项目名。")
		usage()
		return 2
	}

	// 装载规范：旧侧从 pom 读（或 --old 覆盖），新侧由名字+包派生
	old := ReadOld("hermitsim", "1.0.0")
	if oldSlug != "" {
		old = specFrom(oldSlug, "", old.Version)
	}
	activeSpec = old.With(newName, newPkg)

	// 先把派生名打给人看——**干跑的最大价值就是让人在写盘前发现派错了**
	fmt.Println("=== 命名规范（派生自新项目名） ===")
	fmt.Println(activeSpec.String())
	fmt.Println()

	// 第一维：内容替换
	contentChanged, err := walk(repoRoot, write)
	if err != nil {
		fmt.Fprintf(os.Stderr, "[错误] 内容替换阶段: %v\n", err)
		return 1
	}
	// 第二维：文件/目录改名
	pairs := collectRenames(repoRoot, activeSpec)
	renamed, rerr := applyRenames(pairs, write)
	if rerr != nil {
		fmt.Fprintf(os.Stderr, "[错误] 改名阶段: %v\n", rerr)
		return 1
	}

	contentTotal := 0
	for _, c := range contentChanged {
		contentTotal += c.n
	}
	label := "计划修改"
	if write {
		label = "已修改"
	}
	fmt.Printf("%s：内容 %d 个文件 / %d 处替换；改名 %d 个文件或目录\n",
		label, len(contentChanged), contentTotal, renamed)

	if report || !write {
		fmt.Println("")
		fmt.Println("--- 内容替换（按命中数降序） ---")
		sort.Slice(contentChanged, func(i, j int) bool { return contentChanged[i].n > contentChanged[j].n })
		for _, c := range contentChanged {
			fmt.Printf("  %4d  %s\n", c.n, c.rel)
		}
		fmt.Println("")
		fmt.Println("--- 文件/目录改名 ---")
		for _, p := range pairs {
			fmt.Printf("  %s\n    -> %s\n", p.old, p.new)
		}
	}
	if !write {
		fmt.Println("")
		fmt.Println("（以上为预演，未写盘。确认派生与清单无误后加 --apply 真改）")
	}
	return 0
}

// flagValue 取 flag 的值：--pkg X（吃掉下一个参数）或 --pkg=X。
// 缺值返回 ok=false（调用方负责报 usage 并返回 2）。
func flagValue(arg, flag string, args []string, i *int) (string, bool) {
	if hasPrefix(arg, flag+"=") {
		return trimPrefix(arg, flag+"="), true
	}
	if *i+1 < len(args) {
		*i++
		return args[*i], true
	}
	fmt.Fprintf(os.Stderr, "%s 缺值\n", flag)
	return "", false
}

func hasPrefix(s, p string) bool { return len(s) >= len(p) && s[:len(p)] == p }

func trimPrefix(s, p string) string { return s[len(p):] }
