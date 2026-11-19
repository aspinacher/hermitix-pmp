// Package docs 文档规范守卫：查「必备文档在不在」「死链」「新文档挂没挂导航」。
//
// 从 `tools/dev/check_docs.py` 迁来。
//
// ## 为什么做这个
//
// 本会话（2026-11-07）按软件项目规范补了七类文档，过程中**同一类错各犯 4 次**：
//  1. `docs/*.md` 引用同级的 `docs/子目录/` 时多写 `../`（docs/ 比仓库根只隔一层）；
//  2. 新增文档忘挂 `docs/README.md` 导航（`agents/` 三篇曾是孤儿，本轮补 runbook 时又险犯）。
//
// 两类错都有**机器可判**的判据，故固化成守卫——比在 CONTRIBUTING 里写"别手数"更可靠。
//
// 退出码 0 = 全过。
package docs

import (
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix/hutil/internal/paths"
)

// REQUIRED 规范要求的文档：键 -> 路径（相对仓库根）。
// 新增 docs/ 子目录或规范要求的文档时，把键加进来。
var required = map[string]string{
	"README（门面）":       "README.md",
	"CONTRIBUTING（参与）": "CONTRIBUTING.md",
	"CHANGELOG（变更）":    "CHANGELOG.md",
	"CONTEXT（术语）":      "CONTEXT.md",
	"CLAUDE（项目约定）":     "CLAUDE.md",
	"docs 总览":          "docs/README.md",
	"快速开始":             "docs/用户手册/快速开始.md",
	"架构":               "docs/architecture",
	"运维手册":             "docs/运维手册",
	"测试":               "docs/开发手册/testing.md",
	"安全":               "docs/security.md",
	"决策记录":             "docs/开发手册/adr",
}

// NAV_ENTRIES docs/README.md 的导航必须提到这些（防新增文档成孤儿）。
// 三通道目录（四字中文）+ 共享层：漏一个就允许对应文档成孤儿。
var navEntries = []string{"用户手册/", "开发手册/", "运维手册/", "architecture/", "security.md", "agents/"}

// SKIP_DIRS 不参与死链检查的目录（历史档/记忆档）。
var skipDirs = map[string]bool{
	".git": true, ".scratch": true, ".claude": true, "target": true,
	"node_modules": true, ".unpacked": true,
}

// linkRe 匹配 markdown 链接目标 `](...)`。不匹配图片 `![](...)`：
// 图片多且常指向外链或不存在的小图标，纳入死链会刷屏（Python 版同口径）。
var linkRe = regexp.MustCompile(`\]\(([^)]+)\)`)

// Run 入口。
func Run(_ []string) int {
	fmt.Println("== 文档规范守卫 ==")
	ok := true

	if miss := checkRequired(); len(miss) > 0 {
		fmt.Printf("  必备文档: 缺 %d\n", len(miss))
		for _, m := range miss {
			fmt.Printf("     !! 缺 %s\n", m)
		}
		ok = false
	} else {
		fmt.Printf("  必备文档: %d/%d 在\n", len(required), len(required))
	}

	if miss := checkNav(); len(miss) > 0 {
		fmt.Printf("  docs/README 导航: 漏 %s\n", miss)
		for _, m := range miss {
			fmt.Printf("     !! 未提到 %s\n", m)
		}
		ok = false
	} else {
		fmt.Println("  docs/README 导航: 齐")
	}

	if dead := checkDeadLinks(); len(dead) > 0 {
		fmt.Printf("  死链: %d 条\n", len(dead))
		for _, d := range dead {
			fmt.Printf("     !! %s\n", d)
		}
		ok = false
	} else {
		fmt.Println("  死链: 无")
	}

	fmt.Println()
	if ok {
		fmt.Println("文档规范守卫：全部通过")
		return 0
	}
	fmt.Println("文档规范守卫：未通过（上面每一条都要修）")
	return 1
}

// checkRequired 必备文档是否都在。
func checkRequired() []string {
	var miss []string
	for name, rel := range required {
		if !existsAny(paths.Join(paths.Root, filepath.FromSlash(rel))) {
			miss = append(miss, fmt.Sprintf("%s -> %s", name, rel))
		}
	}
	sort.Strings(miss) // 输出稳定：map 遍历是随机的
	return miss
}

// checkNav docs/README.md 是否提到每个必备导航项。
func checkNav() []string {
	raw, err := os.ReadFile(paths.Join(paths.Root, "docs", "README.md"))
	if err != nil {
		return []string{fmt.Sprintf("（读不到 docs/README.md: %v）", err)}
	}
	nav := string(raw)
	var miss []string
	for _, d := range navEntries {
		if !strings.Contains(nav, d) {
			miss = append(miss, d)
		}
	}
	return miss
}

// checkDeadLinks 扫全仓 markdown 的相对链接，报指向不存在目标的。
//
// 跳过 http(s) 外链与锚点（`#...`）——前者无网可验，后者同文件内跳转不该判死。
// 也跳过 SKIP_DIRS（历史档/记忆档里的引用本就指向已归档物）。
func checkDeadLinks() []string {
	var bad []string

	err := filepath.WalkDir(paths.Root, func(p string, d os.DirEntry, err error) error {
		if err != nil {
			return nil // 读不了的目录不扫，别让守卫自己崩
		}
		if d.IsDir() {
			if skipDirs[d.Name()] {
				return filepath.SkipDir
			}
			return nil
		}
		if !strings.HasSuffix(p, ".md") {
			return nil
		}

		text, err := os.ReadFile(p)
		if err != nil {
			bad = append(bad, fmt.Sprintf("%s: 读不了", rel(p)))
			return nil
		}
		for _, m := range linkRe.FindAllStringSubmatch(string(text), -1) {
			link := m[1]
			if strings.HasPrefix(link, "http") || strings.HasPrefix(link, "#") {
				continue
			}
			// `path#anchor` 只取 path 段；URL 解码（空格等 %XX）
			target := link
			if i := strings.Index(target, "#"); i >= 0 {
				target = target[:i]
			}
			if target == "" {
				continue
			}
			if unescaped, uerr := url.PathUnescape(target); uerr == nil {
				target = unescaped
			}
			abs := filepath.Join(filepath.Dir(p), filepath.FromSlash(target))
			if !existsAny(abs) {
				bad = append(bad, fmt.Sprintf("%s -> %s", rel(p), link))
			}
		}
		return nil
	})
	if err != nil {
		bad = append(bad, fmt.Sprintf("（遍历仓库失败: %v）", err))
	}
	return bad
}

// existsAny 文件存在，或目录存在（目录有内容才算——空目录视同不存在更合理）。
func existsAny(p string) bool {
	fi, err := os.Stat(p)
	if err != nil {
		return false
	}
	if !fi.IsDir() {
		return true
	}
	ents, err := os.ReadDir(p)
	return err == nil && len(ents) > 0
}

// rel 相对仓库根的 posix 路径（报告里用，避免绝对路径刷屏）。
func rel(p string) string {
	r, err := filepath.Rel(paths.Root, p)
	if err != nil {
		return p
	}
	return filepath.ToSlash(r)
}
