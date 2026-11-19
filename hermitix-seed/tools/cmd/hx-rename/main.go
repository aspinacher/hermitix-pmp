// hx-rename 全库机械重命名：按一张**有序替换表**同时改文件内容与文件路径。
//
// 为什么需要它：本会话要把项目从 hermitix-seed 改名为 hermitix-seed，
// 名字散落在 1700+ 处（Java 包名 1285、错误码 176、工具前缀 150+、
// 配置名/资源路径/文档示例…）。**手工改必漏**——漏一处的症状是
// 「大部分地方好了、某条路径 404」，而这种半成品比不改更难查。
// 名字这东西以后可能还会改，所以把机制沉淀成工具，下次只改表。
//
// 设计要点：
//  1. **表驱动、按序应用**：长词优先于短词（hx-mvn 先于 hx，
//     com.bb_docs.hermitix 先于 hermitix-seed），否则短词先把长词切碎。
//  2. **字节级替换**：按字节读写，不触碰行尾——仓库里 CRLF 与 LF
//     混存（坑 7），文本模式整体覆写会把 LF 文件变成 CRLF。
//  3. **词边界可控**：短 token（hx）必须 \b 词边界，否则 "through" → "throuxh"。
//  4. **git mv 保历史**：文件重命名走 git mv，blame 不断。
//  5. **默认 dry-run**：不打印计划就不动手；--yes 才真改。
//
// 用法：
//
//	hx-rename                      # dry-run：只打印将改什么
//	hx-rename --table rules.json   # 用自定义替换表（同格式）
//	hx-rename --yes                # 确认执行
//	hx-rename --table rules.json --yes
//	hx-rename --check              # 只检查有没有遗留旧名字（改完后用）
package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

// rule 一条替换规则。word=true 时按 \b 词边界匹配（用于 hx 这类短 token）。
type rule struct {
	Old  string `json:"old"`
	New  string `json:"new"`
	Word bool   `json:"word,omitempty"`
	Note string `json:"note,omitempty"`

	re *regexp.Regexp
}

func (r *rule) compile() error {
	if r.Old == "" {
		return fmt.Errorf("规则 old 不能为空")
	}
	pattern := regexp.QuoteMeta(r.Old)
	if r.Word {
		pattern = "\\b" + pattern + "\\b"
	}
	re, err := regexp.Compile(pattern)
	if err != nil {
		return err
	}
	r.re = re
	return nil
}

// defaultRules 内置替换表——本次 hermitix-seed → hermitix-seed 的名字映射。
//
// **顺序即语义**：从最具体到最笼统。改这张表就能做下一次改名，
// 新增规则时想清楚它该插在哪——插错了会被前面的规则先切碎。
func defaultRules() []rule {
	return []rule{
		// Java 包名（含路径 src/**/com/bb_docs/hermitix-seed → hermitix）
		{Old: "com.bb_docs.hermitix", New: "com.bb_docs.hermitix",
			Note: "Java 包名：用户指定 com.bb_docs.hermitix. 开头"},

		// 插件资源命名空间（plugin.json / builtin.json 所在目录）
		{Old: "META-INF/hermitix", New: "META-INF/hermitix",
			Note: "插件资源命名空间"},

		// 错误码（docs/14 §6 的机读契约）
		{Old: "HERMITIX-SEED-", New: "HERMITIX-SEED-",
			Note: "错误码前缀"},

		// 环境变量名（连字符不能进变量名，单列一条）
		{Old: "HERMITIX_", New: "HERMITIX_",
			Note: "环境变量名前缀"},

		// Rust crate
		{Old: "hermitix-seed-desktop", New: "hermitix-seed-desktop",
			Note: "桌面端 crate 名"},

		// hx demo 建的演示工作区
		{Old: "hermitix-seed-demo", New: "hermitix-seed-demo",
			Note: "演示工作区目录名"},

		// pack 默认产出名（.gitignore 也按这个名字放行）
		{Old: "hermitix-seed-pack.zip", New: "hermitix-seed-pack.zip",
			Note: "pack 默认产出名"},

		// 工作区配置文件名
		{Old: "hermitix-seed.yaml", New: "hermitix-seed.yaml",
			Note: "工作区配置文件名"},

		// Go module 路径
		{Old: "github.com/aspinacher/hermitix-seed", New: "github.com/aspinacher/hermitix-seed",
			Note: "Go module 路径"},

		// 工具前缀（逐个列，长词优先——必须排在裸 hx 之前）
		{Old: "hx-mvn", New: "hx-mvn", Note: "工具名"},
		{Old: "hx-run", New: "hx-run", Note: "工具名"},
		{Old: "hx-smoke", New: "hx-smoke", Note: "工具名"},
		{Old: "hx-probe", New: "hx-probe", Note: "工具名"},
		{Old: "hx-deps", New: "hx-deps", Note: "工具名"},
		{Old: "hx-stamp", New: "hx-stamp", Note: "工具名"},
		{Old: "hx-file", New: "hx-file", Note: "工具名"},
		{Old: "hx-edit", New: "hx-edit", Note: "工具名"},
		{Old: "hx-rename", New: "hx-rename", Note: "工具名（自身）"},
		{Old: "hx.cmd", New: "hx.cmd", Note: "根目录启动器"},

		// 裸 hx（词边界）：文档里的 `hx run x.groovy` 这类用法
		{Old: "hx", New: "hx", Word: true, Note: "工具前缀（裸词）"},

		// 兜底：剩下的 hermitix-seed 一律变项目名
		{Old: "hermitix-seed", New: "hermitix-seed",
			Note: "兜底：项目名"},
	}
}

// textExts 参与内容替换的扩展名。**二进制一律跳过**——按字节替换
// 会损坏图片/jar/class。assets 与打包产物不在 git 里，天然安全。
var textExts = map[string]bool{
	".java": true, ".go": true, ".md": true, ".xml": true, ".cmd": true,
	".yaml": true, ".yml": true, ".json": true, ".txt": true, ".html": true,
	".properties": true, ".csv": true, ".tsv": true,
}

func isText(path string) bool {
	ext := strings.ToLower(filepath.Ext(path))
	if ext == "" {
		base := filepath.Base(path)
		return base == ".gitignore" || base == ".gitattributes"
	}
	return textExts[ext]
}

func main() {
	buildutil.ForceUtf8()

	tablePath := ""
	yes := false
	checkOnly := false
	args := os.Args[1:]
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "--table":
			i++
			if i >= len(args) {
				buildutil.Die("--table 后要跟文件路径")
			}
			tablePath = args[i]
		case "--yes":
			yes = true
		case "--check":
			checkOnly = true
		default:
			buildutil.Die("未知参数：%s（只看 --table/--yes/--check）", args[i])
		}
	}

	root := buildutil.RepoRoot()
	if root == "" {
		buildutil.Die("未找到仓库根目录（向上找不到 pom.xml）；请在仓库内调用")
	}

	var rules []rule
	if tablePath != "" {
		data, err := os.ReadFile(tablePath)
		if err != nil {
			buildutil.Die("读替换表失败：%v", err)
		}
		if err := json.Unmarshal(data, &rules); err != nil {
			buildutil.Die("解析替换表失败（要 JSON 数组）：%v", err)
		}
		if len(rules) == 0 {
			buildutil.Die("替换表是空的——什么都不做")
		}
	} else {
		rules = defaultRules()
	}
	for i := range rules {
		if err := rules[i].compile(); err != nil {
			buildutil.Die("第 %d 条规则编译失败：%v", i+1, err)
		}
	}

	if checkOnly {
		leftovers := scanLeftovers(root, rules)
		if len(leftovers) == 0 {
			fmt.Println("✓ 全库无旧名字遗留")
			return
		}
		fmt.Printf("✗ 还有 %d 处旧名字遗留：\n", len(leftovers))
		for _, l := range leftovers {
			fmt.Println("  " + l)
		}
		os.Exit(1)
	}

	files, err := trackedFiles(root)
	if err != nil {
		buildutil.Die("%v", err)
	}

	contentChanges := 0
	fileHits := 0
	for _, f := range files {
		if !isText(f) {
			continue
		}
		p := filepath.Join(root, filepath.FromSlash(f))
		orig, err := os.ReadFile(p)
		if err != nil {
			continue
		}
		updated := applyRules(orig, rules)
		if bytes.Equal(orig, updated) {
			continue
		}
		hits := countRuleHits(orig, rules)
		contentChanges++
		fileHits += hits
		if !yes {
			fmt.Printf("  [内容] %-58s  %d 处\n", f, hits)
			continue
		}
		if err := os.WriteFile(p, updated, 0o644); err != nil {
			buildutil.Die("写回 %s 失败：%v", f, err)
		}
	}

	renames := planRenames(files, rules)
	if !yes {
		for _, rn := range renames {
			fmt.Printf("  [路径] %-58s → %s\n", rn.from, rn.to)
		}
		fmt.Printf("\n计划：改 %d 个文件的内容（共 %d 处替换），重命名 %d 个文件。\n",
			contentChanges, fileHits, len(renames))
		fmt.Println("确认执行请加 --yes；只想验收残留请用 --check。")
		return
	}

	for _, rn := range renames {
		from := filepath.Join(root, filepath.FromSlash(rn.from))
		to := filepath.Join(root, filepath.FromSlash(rn.to))
		if err := os.MkdirAll(filepath.Dir(to), 0o755); err != nil {
			buildutil.Die("建目录失败：%v", err)
		}
		if err := gitMove(root, from, to); err != nil {
			buildutil.Die("重命名 %s → %s 失败：%v", rn.from, rn.to, err)
		}
	}
	pruneEmptyDirs(root)

	fmt.Printf("完成：改了 %d 个文件的内容（共 %d 处替换），重命名 %d 个文件。\n",
		contentChanges, fileHits, len(renames))
	fmt.Println("下一步：go build ./... && cargo check --manifest-path desktop/Cargo.toml && hx-mvn -o test")
}

// ---- 底层 ----

// applyRules 按表序做字节级替换（行尾天然保留）。
func applyRules(data []byte, rules []rule) []byte {
	out := data
	for i := range rules {
		out = rules[i].re.ReplaceAll(out, []byte(rules[i].New))
	}
	return out
}

// countRuleHits 数一数会改多少处（给 dry-run 的计划用）。
func countRuleHits(data []byte, rules []rule) int {
	n := 0
	text := string(data)
	for i := range rules {
		n += len(rules[i].re.FindAllStringIndex(text, -1))
	}
	return n
}

// trackedFiles git 跟踪的文件（相对路径，正斜杠）。
func trackedFiles(root string) ([]string, error) {
	cmd := exec.Command("git", "-C", root, "ls-files")
	out, err := cmd.Output()
	if err != nil {
		return nil, fmt.Errorf("git ls-files 失败：%v", err)
	}
	var files []string
	for _, line := range strings.Split(string(out), "\n") {
		line = strings.TrimSpace(line)
		if line != "" {
			files = append(files, line)
		}
	}
	sort.Strings(files)
	return files, nil
}

type rename struct{ from, to string }

// planRenames 算出哪些文件要改名：路径本身套用同一张表。
func planRenames(files []string, rules []rule) []rename {
	var out []rename
	seen := map[string]bool{}
	for _, f := range files {
		nf := applyRules([]byte(f), rules)
		np := string(nf)
		if np == f || seen[np] {
			continue
		}
		seen[np] = true
		out = append(out, rename{from: f, to: np})
	}
	return out
}

// gitMove 优先 git mv（保 blame），失败退回普通 rename。
func gitMove(root, from, to string) error {
	if err := exec.Command("git", "-C", root, "mv", from, to).Run(); err != nil {
		return os.Rename(from, to)
	}
	return nil
}

// pruneEmptyDirs 清掉搬空后剩下的旧目录（自底向上）。
func pruneEmptyDirs(root string) {
	var dirs []string
	_ = filepath.Walk(root, func(p string, info os.FileInfo, err error) error {
		if err != nil || !info.IsDir() {
			return nil
		}
		base := filepath.Base(p)
		if base == ".git" || base == "target" || base == "output" {
			return filepath.SkipDir
		}
		dirs = append(dirs, p)
		return nil
	})
	sort.Sort(sort.Reverse(sort.StringSlice(dirs)))
	for _, d := range dirs {
		entries, err := os.ReadDir(d)
		if err == nil && len(entries) == 0 {
			_ = os.Remove(d)
		}
	}
}

// scanLeftovers 全库扫旧名字（--check 用）：按路径与内容两个维度。
func scanLeftovers(root string, rules []rule) []string {
	files, err := trackedFiles(root)
	if err != nil {
		return []string{err.Error()}
	}
	var out []string
	check := func(path string, data []byte) {
		for i := range rules {
			if hits := rules[i].re.FindAllString(string(data), -1); len(hits) > 0 {
				out = append(out, fmt.Sprintf("%s ← %q ×%d", path, hits[0], len(hits)))
				break
			}
		}
	}
	for _, f := range files {
		check("路径 " + f, []byte(f))
		if !isText(f) {
			continue
		}
		p := filepath.Join(root, filepath.FromSlash(f))
		if data, err := os.ReadFile(p); err == nil {
			check("内容 " + f, data)
		}
	}
	sort.Strings(out)
	return out
}
