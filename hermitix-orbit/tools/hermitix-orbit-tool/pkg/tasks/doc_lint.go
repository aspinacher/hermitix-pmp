package tasks

import (
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/config"
)

// doc_lint：docs/ 命名与索引自检（由 Python 版等价迁移，T-20 切片 3）。
//
// 校验六件事：一级目录名（两位序号+四汉字）、文件名、入口页（只认一级目录的 00_索引.md）、
// README 索引覆盖、文档内相对链接落地（断链）、module.json requires/imports 引用存在性。例外（机器读写的产物）在 docAllow 逐个登记。
type docLintTask struct{}

func (docLintTask) Run(opts []config.Option) error                    { return runDocLint(nil) }
func (docLintTask) RunWith(opts []config.Option, args []string) error { return runDocLint(args) }
func (docLintTask) Desc() string                                      { return "docs/ 命名与索引自检（--list 只打印现状）" }

func init() { Register("doc_lint", docLintTask{}) }

var (
	docDirRe  = regexp.MustCompile(`^\d{2}_[一-龥]{4}$`)
	docFileRe = regexp.MustCompile(`^\d{2}_[一-龥A-Za-z0-9_-]+\.md$`)
	docDateRe = regexp.MustCompile(`^\d{4}-\d{2}-\d{2}-.+\.md$`)
	mdLinkRe  = regexp.MustCompile(`\[[^\]]*\]\(([^)\s]+)\)`)
)

const docDecisionDir = "docs/09_决策记录"

// docAllow 不适用命名规则的产物/特例：路径（相对仓库根，斜杠分隔）→ 理由。登记即说明理由。
var docAllow = map[string]string{
	"docs/README.md":                              "docs 根索引；根级索引不加序号，避免与 00_索引 混淆",
	"docs/06_接口参考/openapi.json":                   "由 `hermitix-orbit-tool api_doc` 生成、被 `hermitix-orbit-tool contract_probe` 读取，名字与位置固定",
	"docs/05_开发指南/提示词/v1.0_summarize_report.txt":  "提示词模板，被 `hermitix-orbit-tool llm_template` 读取，保持 .txt",
	"docs/07_协作规范/评审模板/command-task.schema.json":  "结构化任务卡 schema（09_交付审查机制 §七采纳自 hermitix-htpc/研发流程），JSON 模板保持 .json",
	"docs/07_协作规范/评审模板/command-task.example.json": "结构化任务卡示例（同上），JSON 模板保持 .json",
	"docs/07_协作规范/评审模板/阶段门评审.md":                  "阶段门评审记录模板（09_交付审查机制 §七采纳自 hermitix-htpc/研发流程），模板不加序号",
	"docs/07_协作规范/评审模板/实验记录.md":                   "单变量实验记录模板（同上），模板不加序号",
}

func runDocLint(args []string) error {
	listOnly := false
	for _, a := range args {
		if a == "--list" {
			listOnly = true
		}
	}
	root := RepoRoot()
	docs := filepath.Join(root, "docs")
	entries, err := os.ReadDir(docs)
	if err != nil {
		return fmt.Errorf("docs/ 目录不存在")
	}
	var topDirs []string
	var listing []string
	for _, e := range entries {
		rel := "docs/" + e.Name()
		if e.IsDir() {
			listing = append(listing, "  "+rel)
		} else {
			listing = append(listing, rel)
		}
		if e.IsDir() {
			topDirs = append(topDirs, e.Name())
		}
	}
	sort.Strings(topDirs)
	var problems []string

	for _, name := range topDirs {
		if !docDirRe.MatchString(name) {
			problems = append(problems, fmt.Sprintf("目录名不合规（应为「两位序号_中文名」）：docs/%s", name))
		}
		dir := filepath.Join(docs, name)
		hasIndex := false
		_ = filepath.WalkDir(dir, func(path string, d fs.DirEntry, werr error) error {
			if werr != nil || d.IsDir() {
				return nil
			}
			rel, _ := filepath.Rel(root, path)
			relSlash := filepath.ToSlash(rel)
			if _, ok := docAllow[relSlash]; ok {
				return nil
			}
			if filepath.Ext(path) != ".md" {
				problems = append(problems, fmt.Sprintf("非 .md 文件未登记进 ALLOW（登记时要写清理由）：%s", relSlash))
				return nil
			}
			// 决策记录按日期排序，日期即序号——只认它自己的格式（入口页照常）
			if filepath.ToSlash(filepath.Dir(rel)) == docDecisionDir {
				if d.Name() == "00_索引.md" {
					hasIndex = true
				} else if !docDateRe.MatchString(d.Name()) {
					problems = append(problems, fmt.Sprintf("决策记录名不合规（应为 YYYY-MM-DD-主题.md）：%s", relSlash))
				}
				return nil
			}
			if !docFileRe.MatchString(d.Name()) {
				problems = append(problems, fmt.Sprintf("文件名不合规（应为「两位序号_中文名.md」）：%s", relSlash))
			}
			// 入口页只认一级目录直下的 00_索引.md（与原版一致）
			if filepath.Dir(path) == dir && d.Name() == "00_索引.md" {
				hasIndex = true
			}
			return nil
		})
		if !hasIndex {
			problems = append(problems, fmt.Sprintf("缺入口页 00_索引.md：docs/%s/", name))
		}
	}

	// 断链：文档内相对链接必须能落地（http/mailto/锚点/尖括号目标跳过）
	_ = filepath.WalkDir(docs, func(path string, d fs.DirEntry, werr error) error {
		if werr != nil || d.IsDir() || !strings.HasSuffix(path, ".md") {
			return nil
		}
		raw, rerr := os.ReadFile(path)
		if rerr != nil {
			return nil
		}
		rel, _ := filepath.Rel(root, path)
		for _, m := range mdLinkRe.FindAllStringSubmatch(string(raw), -1) {
			target := m[1]
			if strings.HasPrefix(target, "http://") || strings.HasPrefix(target, "https://") ||
				strings.HasPrefix(target, "mailto:") || strings.HasPrefix(target, "#") ||
				strings.HasPrefix(target, "<") {
				continue
			}
			clean := strings.TrimSpace(strings.SplitN(target, "#", 2)[0])
			if clean == "" {
				continue
			}
			resolved := filepath.Join(filepath.Dir(path), filepath.FromSlash(clean))
			if _, serr := os.Stat(resolved); serr != nil {
				problems = append(problems, fmt.Sprintf("断链：%s → %s", filepath.ToSlash(rel), target))
			}
		}
		return nil
	})

	// 索引覆盖：README 必须链到每个一级目录
	raw, rerr := os.ReadFile(filepath.Join(docs, "README.md"))
	if rerr != nil {
		problems = append(problems, "缺 docs/README.md 索引")
	} else {
		text := string(raw)
		for _, name := range topDirs {
			if !strings.Contains(text, name) {
				problems = append(problems, fmt.Sprintf("docs/README.md 索引里没有链到：%s/", name))
			}
		}
	}

	if listOnly {
		fmt.Println("=== docs/ 现状 ===")
		fmt.Println(strings.Join(listing, "\n"))
		fmt.Printf("\n（自检发现 %d 处不合规；--list 不判失败）\n", len(problems))
		return nil
	}
	// S-312 P4: 功能设计一致性四查（先行两查）
	problems = append(problems, checkFpReconcile(docs)...)
	problems = append(problems, checkDesignFreshness(docs)...)
	// D5 遗留 5（拍板点 4 配套）：requires/imports 引用存在性对账
	problems = append(problems, checkModuleRequires(root)...)
	// 09 号 §三.8（gate 8，FAIL）：FP 状态七枚举（总览 + 各域 01_功能点清单）
	problems = append(problems, checkFpStatusEnum(docs)...)
	// 09 号 §三.9（gate 9，WARN 不阻断）：设计册「最后核对」变更须当日登记 17 号
	warns := checkChangeRecord(root)
	if len(problems) > 0 {
		fmt.Printf("文档规范自检**不通过**：%d 处\n\n", len(problems))
		for _, p := range problems {
			fmt.Printf("  - %s\n", p)
		}
		if len(warns) > 0 {
			fmt.Printf("\n另 %d 条警告（[warn] 不计入失败数）：\n", len(warns))
			for _, w := range warns {
				fmt.Printf("  [warn] %s\n", w)
			}
		}
		fmt.Println("\n约定见 CLAUDE.md「铁律二」。")
		return fmt.Errorf("文档规范自检不通过：%d 处", len(problems))
	}
	fmt.Println("文档规范自检通过：命名、入口页、索引覆盖均合规。")
	for _, w := range warns {
		fmt.Printf("[warn] %s\n", w)
	}
	if len(warns) > 0 {
		fmt.Printf("（%d 条警告不计入失败数，机制见 09_交付审查机制 §三.9）\n", len(warns))
	}
	return nil
}
