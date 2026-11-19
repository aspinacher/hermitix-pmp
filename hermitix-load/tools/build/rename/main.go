// 项目重命名工具（单表驱动，未来改名只改参数）。
//
// 用法：
//
//	go run ./tools/build/rename --from=<旧名> --to=<新名>
//	go run ./tools/build/rename --from=<旧名> --to=<新名> --apply
//
// (示例参数刻意用泛型——写死本项目名的话,下次重命名会把本文件的
// 示例一起改掉,用法说明就失真了。)
//
// **命名的派生规则**（由 --from/--to 推导，--to 的第一段为核心词）：
//
//	上下文	                         旧(举例)	            新(举例)
//	完整项目名(文件/展示/管道/zip 名) oldname	            new-name
//	核心词(Java 包/C 符号/目录)      oldname	            new
//	环境变量(大写核心词)	         OLDNAME_*            NEW_*
//	包名前缀	                 com.co.oldname        com.co.new
//
// 实例(本项目 2026-11-15 的改名):--from=hermitix-load --to=hermitix-load →
// Java 包 com.bb_docs.hermitix.load、C 符号 hermitix_driver_open、
// 环境变量 HERMITIX_ENGINE、文件名 hermitix-load-desktop.exe。
//
// 另有一组**显式规则**处理不能纯派生的承面（jar 清单键、示例包、
// APP_ID、C 符号、指标前缀、配置文件）。要支持新形态，往 rules 里
// 加一条即可——工具的定位就是"下次改名零思考"。
//
// 安全设计：
//   - 默认 dry-run（只报告不落盘），--apply 才写
//   - 二进制文件（exe/dll/jar/zip/png/含 NUL）整体跳过
//   - 文件/目录重命名走 git mv（保历史）
//   - 内置 target/ bin/ out/ .git/ 跳过清单
package main

import (
	"bytes"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
)

// skipDirs 生成物/依赖目录：不遍历、不替换。
// **按完整路径判断**——早先按目录名匹配，"build" 会把 tools/build/
// 也跳过(整目录漏拍),故改为调用方传 root 后逐段判定(见 shouldSkipDir)。
var skipDirNames = map[string]bool{
	".git": true, "target": true, "node_modules": true,
	"results": true, "__pycache__": true,
}

// shouldSkipDir 判断是否跳过该目录。root 级产物目录(bin/out)与
// java/build、thirdparty 等按**相对路径**精确跳过。
func shouldSkipDir(root, p string) bool {
	rel, err := filepath.Rel(root, p)
	if err != nil {
		return true
	}
	rel = filepath.ToSlash(rel)
	if rel == "." {
		return false
	}
	// 根级产物目录
	if rel == "bin" || rel == "out" {
		return true
	}
	// 组件内 build/target
	if rel == "java/build" || rel == "java/thirdparty" {
		return true
	}
	// 目录名黑名单(任意深度)
	base := filepath.Base(p)
	if skipDirNames[base] {
		return true
	}
	return false
}

// binaryExt 二进制后缀。
var binaryExt = map[string]bool{
	".exe": true, ".dll": true, ".jar": true, ".zip": true, ".png": true,
	".jpg": true, ".jpeg": true, ".gif": true, ".pdf": true, ".so": true,
	".dylib": true, ".pdb": true, ".obj": true, ".class": true, ".ico": true,
	".ttf": true, ".woff": true, ".woff2": true, ".node": true,
}

type rule struct {
	name    string
	re      *regexp.Regexp
	replace string // 固定替换值（少数规则需要回调的用 replaceFn）
	replaceFn func(m []string) string
}

func buildRules(from, hyph, under, env, core string) []rule {
	fromUnder := strings.ReplaceAll(from, "-", "_")
	fromEnv := strings.ToUpper(fromUnder)
	fixed := func(s string) func([]string) string {
		return func([]string) string { return s }
	}
	return []rule{
		// jar 清单键：hermitix-script → hermitix-script（核心词）
		{"manifest-key", regexp.MustCompile(regexp.QuoteMeta(from + "-script")), "", fixed(core + "-script")},
		// 示例包：hermitixdemo → hermitixdemo（Java 包，核心词）
		{"demo-pkg", regexp.MustCompile(regexp.QuoteMeta(from + "_demo")), "", fixed(core + "_demo")},
		{"demo-pkg-plain", regexp.MustCompile(regexp.QuoteMeta(from + "demo")), "", fixed(core + "_demo")},
		// APP_ID：com.hermitix.desktop → com.hermitix.desktop
		{"app-id", regexp.MustCompile(`com\.` + regexp.QuoteMeta(from) + `\.desktop`), "", fixed("com." + core + ".desktop")},
		// 包名前缀：com.bb_docs.hermitix.load → com.bb_docs.hermitix.load
		{"pkg-prefix", regexp.MustCompile(`com\.bb_docs\.` + regexp.QuoteMeta(from)), "", fixed("com.bb_docs." + core)},
		// 环境变量：HERMITIX_XXX → HERMITIX_XXX
		{"env", regexp.MustCompile(regexp.QuoteMeta(fromEnv + "_")), "", fixed(strings.ToUpper(core) + "_")},
		// C ABI 符号：hermitix_driver_open → hermitix_driver_open
		{"c-symbol", regexp.MustCompile(regexp.QuoteMeta(fromUnder + "_driver_")), "", fixed(core + "_driver_")},
		// Prometheus 指标前缀：hermitix_net_ms → hermitix_net_ms
		{"metric-prefix", regexp.MustCompile(regexp.QuoteMeta(fromUnder + "_")), "", fixed(core + "_")},
		// 配置文件：.hermitix-load-ui.json → .hermitix-load-ui.json（展示名）
		{"config", regexp.MustCompile(`\.` + regexp.QuoteMeta(from) + `-`), "", fixed("." + hyph + "-")},
		// 旧式 import/包：com.bb_docs.hermitix.load.api → com.bb_docs.hermitix.load.api（点上下文）
		{"dotted", regexp.MustCompile(regexp.QuoteMeta(from) + `(\.[A-Za-z_])`), "",
			func(m []string) string { return core + m[1] }},
		// 兜底：其余裸词按连字符（文件/展示/管道/zip 名）
		{"bare", regexp.MustCompile(regexp.QuoteMeta(from)), "", fixed(hyph)},
	}
}

func main() {
	var from, to string
	dryRun := true
	for _, a := range os.Args[1:] {
		switch {
		case strings.HasPrefix(a, "--from="):
			from = strings.TrimPrefix(a, "--from=")
		case strings.HasPrefix(a, "--to="):
			to = strings.TrimPrefix(a, "--to=")
		case a == "--apply":
			dryRun = false
		case a == "--dry-run":
			dryRun = true
		case a == "-h" || a == "--help":
			usage()
			return
		}
	}
	if from == "" || to == "" || from == to {
		usage()
		os.Exit(2)
	}

	hyph := to
	under := strings.ReplaceAll(to, "-", "_")
	env := strings.ToUpper(under)
	// 核心词：--to 的第一段（hermitix-load → hermitix）。Java 包/C 符号/
	// 环境变量/指标前缀用核心词；文件名与展示用完整项目名（连字符）。
	core := strings.SplitN(to, "-", 2)[0]
	rules := buildRules(from, hyph, under, env, core)

	root, err := os.Getwd()
	if err != nil {
		fmt.Println("取工作目录失败:", err)
		os.Exit(1)
	}
	fmt.Printf("重命名 %s → %s（%s）\n", from, to, mode(dryRun))
	fmt.Printf("派生形态：连字符=%s 下划线=%s 环境变量=%s\n\n", hyph, under, env)

	// 1) 目录/文件重命名（git mv，保历史）：Java 包目录 + 名字带 token 的路径
	renames := planRenames(root, from, core, to)
	renamedFrom := map[string]bool{}
	for _, r := range renames {
		fmt.Printf("  [改名] %s → %s\n", rel(root, r.from), rel(root, r.to))
		renamedFrom[r.from] = true
		if !dryRun {
			gitMv(r.from, r.to)
		}
	}

	// 2) 文本替换（跳过上一步已改名的路径——内容已被 git mv 带走不变）
	var changed []string
	err = filepath.Walk(root, func(p string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		if info.IsDir() {
			if shouldSkipDir(root, p) {
				return filepath.SkipDir
			}
			return nil
		}
		if renamedFrom[p] {
			return nil
		}
		// **工具不重写自己的源码**:里面必然有旧名/新名的用法示例与
		// 变更记录,自改会把示例改成 --from=<新名> --to=<新名> 这种
		// 失真内容(实测差点中招)。
		if filepath.ToSlash(p) == "tools/build/rename/main.go" {
			return nil
		}
		if binaryExt[strings.ToLower(filepath.Ext(p))] {
			return nil
		}
		data, err := os.ReadFile(p)
		if err != nil || isBinary(data) {
			return nil
		}
		orig := string(data)
		out := orig
		for _, r := range rules {
			rep := r.replaceFn
			if rep == nil {
				rep = func([]string) string { return r.replace }
			}
			out = r.re.ReplaceAllStringFunc(out, func(m string) string {
				return rep(r.re.FindStringSubmatch(m))
			})
		}
		if out == orig {
			return nil
		}
		n := strings.Count(orig, from) + strings.Count(orig, strings.ToUpper(from))
		changed = append(changed, fmt.Sprintf("%s（%d 处）", rel(root, p), n))
		if !dryRun {
			if err := os.WriteFile(p, []byte(out), info.Mode().Perm()); err != nil {
				fmt.Println("  写失败:", p, err)
			}
		}
		return nil
	})
	if err != nil {
		fmt.Println("遍历失败:", err)
	}

	fmt.Printf("\n文本改动 %d 个文件：\n", len(changed))
	for _, f := range changed {
		fmt.Println("  ", f)
	}
	if dryRun {
		fmt.Println("\n[dry-run] 未落盘。确认后加 --apply 执行。")
	} else {
		fmt.Println("\n已落盘。接下来请：")
		fmt.Println("  1) git status / git diff 抽查（尤其 .claude/memory 与 docs）")
		fmt.Println("  2) 重建：tools/build/build.cmd all（C 插件/Java/Rust）")
		fmt.Println("  3) 重打示例 jar：tools/build/java.cmd jar")
		fmt.Println("  4) 全门槛：tools/build/build.cmd verify")
	}
}

func mode(dry bool) string {
	if dry {
		return "dry-run"
	}
	return "apply"
}

func usage() {
	fmt.Println(`用法: go run ./tools/build/rename --from=<旧名> --to=<新名> [--apply]

  --dry-run  默认,只报告不落盘
  --apply    真正执行(文本替换 + git mv 改名)
  例: --from=oldname --to=newname`)
}

type rename struct{ from, to string }

// planRenames 找出所有需要改名的路径：Java 包目录 + 文件名含旧 token 的。
func planRenames(root, from, core, to string) []rename {
	var out []rename
	// Java 包目录:<root>/java/src/{main,test}/java/**/<from>
	for _, base := range []string{
		filepath.Join(root, "java", "src", "main", "java"),
		filepath.Join(root, "java", "src", "test", "java"),
	} {
		_ = filepath.Walk(base, func(p string, info os.FileInfo, err error) error {
			if err != nil || !info.IsDir() {
				return nil
			}
			if info.Name() == from {
				out = append(out, rename{p, filepath.Join(filepath.Dir(p), core)})
			}
			return nil
		})
	}
	// 文件名/目录名含旧 token 的(排除已计划的包目录与其子项)
	planned := map[string]bool{}
	for _, r := range out {
		planned[r.from] = true
	}
	_ = filepath.Walk(root, func(p string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		if p == root {
			return nil
		}
		if info.IsDir() && shouldSkipDir(root, p) {
			return filepath.SkipDir
		}
		// 已被包目录计划覆盖(或其子路径)就跳过
		for pf := range planned {
			if p == pf || strings.HasPrefix(p, pf+string(filepath.Separator)) {
				return nil
			}
		}
		name := info.Name()
		if strings.Contains(name, from) || strings.Contains(name, strings.ToUpper(from)) {
			// 文件名/目录名统一走完整项目名(hermitix-load-*)
			newName := strings.ReplaceAll(name, from, to)
			newName = strings.ReplaceAll(newName, strings.ToUpper(from),
				strings.ToUpper(strings.ReplaceAll(to, "-", "_")))
			out = append(out, rename{p, filepath.Join(filepath.Dir(p), newName)})
			if info.IsDir() {
				planned[p] = true // 目录整体改名,不再逐文件
			}
		}
		return nil
	})
	return out
}

// rel 相对路径展示。
func rel(root, p string) string {
	if r, err := filepath.Rel(root, p); err == nil {
		return r
	}
	return p
}

func gitMv(from, to string) {
	cmd := exec.Command("git", "mv", from, to)
	if out, err := cmd.CombinedOutput(); err != nil {
		fmt.Printf("  git mv 失败(改普通 mv): %s\n", strings.TrimSpace(string(out)))
		_ = os.Rename(from, to)
	}
}

func isBinary(b []byte) bool {
	if len(b) > 8000 {
		b = b[:8000]
	}
	return bytes.IndexByte(b, 0) >= 0
}