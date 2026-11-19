package tasks

import (
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"hermitix-orbit/tool/pkg/config"
)

// layout_lint：前端布局自检（揪出「猜外壳高度」这类写法）——由 Python 版等价迁移（T-20 切片 3）。
//
// 只认**高信号**的一种写法：`calc(<n>vh - <n>px)`——视口减常量给页面根撑高。正确写法是
// 填满内容区（外壳已是 flex 列，页面根用 flex:1 + minHeight:0）。特例（弹窗 portal /
// 独立整屏页）登记在 layoutAllow，登记即说明理由。
type layoutLintTask struct{}

func (layoutLintTask) Run(opts []config.Option) error { return runLayoutLint(nil) }
func (layoutLintTask) RunWith(opts []config.Option, args []string) error { return runLayoutLint(args) }
func (layoutLintTask) Desc() string { return "前端布局自检（猜外壳高度；--list 只打印命中）" }

func init() { Register("layout_lint", layoutLintTask{}) }

// 「视口减常量」的算术——页面根猜外壳高度的典型写法
var layoutVhRE = regexp.MustCompile(`calc\(\s*\d+(?:\.\d+)?vh\s*[-+]`)

var layoutSkipDirs = map[string]bool{
	"node_modules": true, "dist": true, "target": true, "static": true, ".git": true,
}

// 允许出现该写法的**文件**（相对仓库根）→ 理由
var layoutAllow = map[string]string{
	"app/frontend/src/main.tsx": "全局 Modal 视口 CSS（.ant-modal），弹窗 portal 到 body，相对视口定位本就该用 vh",
	"app/plugins/spec-performance/frontend/src/PerfScenarioEditor.tsx": "全屏 Modal（top:0，铺满视口）的 body 高 = 视口减标题栏；同属弹窗 portal 场景",
	"app/plugins/spec-performance/frontend/src/ScriptEditorModal.tsx": "全屏 Modal（width:100vw + top:0）的 body 高 = 视口减标题栏；同属弹窗 portal 场景",
}

// stripLineComments 逐行剥掉 // 与 /* */ 注释（保留行数，便于报行号）。注释里提及旧写法不算命中。
func stripLineComments(lines []string) []string {
	out := make([]string, 0, len(lines))
	inBlock := false
	for _, raw := range lines {
		s := raw
		if inBlock {
			end := strings.Index(s, "*/")
			if end == -1 {
				out = append(out, "")
				continue
			}
			s, inBlock = s[end+2:], false
		}
		for {
			start := strings.Index(s, "/*")
			if start == -1 {
				break
			}
			end := strings.Index(s[start+2:], "*/")
			if end == -1 {
				s, inBlock = s[:start], true
				break
			}
			s = s[:start] + s[start+2+end+2:]
		}
		if cut := strings.Index(s, "//"); cut != -1 {
			s = s[:cut]
		}
		out = append(out, s)
	}
	return out
}

type layoutHit struct {
	rel   string
	line  int
	text  string
	allow bool
}

func runLayoutLint(args []string) error {
	listOnly := false
	for _, a := range args {
		if a == "--list" {
			listOnly = true
		}
	}
	root := RepoRoot()
	appDir := filepath.Join(root, "app")
	var hits []layoutHit
	var problems []string

	_ = filepath.WalkDir(appDir, func(path string, d fs.DirEntry, werr error) error {
		if werr != nil {
			return nil
		}
		if d.IsDir() {
			if layoutSkipDirs[d.Name()] {
				return filepath.SkipDir
			}
			return nil
		}
		if !strings.HasSuffix(path, ".ts") && !strings.HasSuffix(path, ".tsx") {
			return nil
		}
		raw, rerr := os.ReadFile(path)
		if rerr != nil {
			return nil
		}
		rel, _ := filepath.Rel(root, path)
		relSlash := filepath.ToSlash(rel)
		lines := stripLineComments(strings.Split(string(raw), "\n"))
		for i, line := range lines {
			if layoutVhRE.MatchString(line) {
				_, allowed := layoutAllow[relSlash]
				hits = append(hits, layoutHit{relSlash, i + 1, strings.TrimSpace(line), allowed})
				if !allowed {
					problems = append(problems, fmt.Sprintf("疑似「猜外壳高度」（改用 flex:1 + minHeight:0）：%s:%d", relSlash, i+1))
				}
			}
		}
		return nil
	})

	if listOnly {
		fmt.Println("=== calc(vh - px) 命中清单 ===")
		for _, h := range hits {
			mark := ""
			if h.allow {
				mark = "（已登记特例）"
			}
			fmt.Printf("  %s:%d  %s%s\n", h.rel, h.line, h.text, mark)
		}
		fmt.Printf("\n（共 %d 处；--list 不判失败）\n", len(hits))
		return nil
	}
	if len(problems) > 0 {
		fmt.Printf("布局自检**不通过**：%d 处\n\n", len(problems))
		for _, p := range problems {
			fmt.Printf("  - %s\n", p)
		}
		fmt.Println("\n改用「填满内容区」——页面根 `flex:1; minHeight:0`（见 24 册「布局三条铁律」。）")
		fmt.Println("若是弹窗 / 独立整屏页，请登记进 ALLOW 并写清理由。")
		return fmt.Errorf("布局自检不通过：%d 处", len(problems))
	}
	fmt.Printf("布局自检通过：无未登记的「猜外壳高度」写法（已登记特例 %d 处）。\n", len(layoutAllow))
	return nil
}

