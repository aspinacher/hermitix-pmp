package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

// S-312 P4：功能设计一致性四查（先行两查；接口新鲜度与模块边界待 module.json 化后启用）。

var fpIDRe = regexp.MustCompile("[A-Z]{1,4}-[0-9]+")

// checkFpReconcile：功能点总览与各域 01_功能点清单 的 FP 编号对账（域清单有而总览无 → 报）。
func checkFpReconcile(docs string) []string {
	var problems []string
	ovPath := filepath.Join(docs, "08_功能设计", "00_功能点总览.md")
	ovBytes, err := os.ReadFile(ovPath)
	if err != nil {
		return []string{"缺功能点总览：08_功能设计/00_功能点总览.md"}
	}
	ovIds := map[string]bool{}
	for _, id := range fpIDRe.FindAllString(string(ovBytes), -1) {
		ovIds[id] = true
	}
	for _, dom := range domainDirsOf(filepath.Join(docs, "08_功能设计")) {
		listPath := filepath.Join(docs, "08_功能设计", dom, "01_功能点清单.md")
		lb, err := os.ReadFile(listPath)
		if err != nil {
			continue
		}
		for _, id := range fpIDRe.FindAllString(string(lb), -1) {
			if !ovIds[id] {
				problems = append(problems, "FP 对账："+dom+"/"+id+" 在域清单但总览未登记")
			}
		}
	}
	return problems
}

// checkDesignFreshness：设计册册头「最后核对」超 30 天 → stale（未标注的册暂不报）。
func checkDesignFreshness(docs string) []string {
	var problems []string
	cutoff := time.Now().AddDate(0, 0, -30)
	dateRe := regexp.MustCompile("最后核对[:：] *(2026-[0-9]{2}-[0-9]{2}|20[0-9]{2}-[0-9]{2}-[0-9]{2})")
	for _, f := range globMdUnder(filepath.Join(docs, "08_功能设计")) {
		b, err := os.ReadFile(f)
		if err != nil {
			continue
		}
		m := dateRe.FindStringSubmatch(string(b))
		if m == nil {
			continue
		}
		d, err := time.Parse("2006-01-02", m[1])
		if err == nil && d.Before(cutoff) {
			rel := strings.TrimPrefix(filepath.ToSlash(f), filepath.ToSlash(docs)+"/")
			problems = append(problems, "设计册新鲜度："+rel+"（最后核对 "+m[1]+" 超 30 天）")
		}
	}
	return problems
}

// checkModuleRequires：module.json 的 requires / imports 声明的模块 id 必须存在——
// app/modules/<id>/（模块目录）或内核内嵌 app/backend/src/main/resources/modules/<id>/ 二者有其一，
// 缺失即报（D5 拍板点 4 配套：requires 保留为纯声明，但对账必须机械可验、不许烂掉）。
func checkModuleRequires(root string) []string {
	var problems []string
	known := map[string]bool{}
	type moduleDecl struct {
		rel      string
		requires []string
		imports  []string
	}
	var declared []moduleDecl
	roots := []string{
		filepath.Join(root, "app", "modules"),
		filepath.Join(root, "app", "backend", "src", "main", "resources", "modules"),
	}
	for _, base := range roots {
		entries, err := os.ReadDir(base)
		if err != nil {
			continue
		}
		for _, e := range entries {
			if !e.IsDir() {
				continue
			}
			data, err := os.ReadFile(filepath.Join(base, e.Name(), manifestName))
			if err != nil {
				continue
			}
			var head struct {
				ID       string   `json:"id"`
				Requires []string `json:"requires"`
				Imports  []string `json:"imports"`
			}
			if json.Unmarshal(data, &head) != nil || head.ID == "" {
				continue
			}
			known[head.ID] = true
			rel, _ := filepath.Rel(root, filepath.Join(base, e.Name(), manifestName))
			declared = append(declared, moduleDecl{rel: filepath.ToSlash(rel), requires: head.Requires, imports: head.Imports})
		}
	}
	if len(declared) == 0 {
		return []string{"requires 对账：app/modules 与内核内嵌均未发现 " + manifestName + "——模块目录口径或结构变了，请核对该查"}
	}
	for _, d := range declared {
		for _, ref := range d.requires {
			if ref != "" && !known[ref] {
				problems = append(problems, fmt.Sprintf("requires 对账：%s 的 requires=[%s] 指向的模块 id 不存在（app/modules 与内核内嵌均无）", d.rel, ref))
			}
		}
		for _, ref := range d.imports {
			if ref != "" && !known[ref] {
				problems = append(problems, fmt.Sprintf("requires 对账：%s 的 imports=[%s] 指向的模块 id 不存在（app/modules 与内核内嵌均无）", d.rel, ref))
			}
		}
	}
	return problems
}

func domainDirsOf(base string) []string {
	var out []string
	entries, err := os.ReadDir(base)
	if err != nil {
		return out
	}
	for _, e := range entries {
		if e.IsDir() {
			out = append(out, e.Name())
		}
	}
	return out
}

func globMdUnder(base string) []string {
	var out []string
	_ = filepath.Walk(base, func(p string, info os.FileInfo, err error) error {
		if err == nil && !info.IsDir() && strings.HasSuffix(p, ".md") {
			out = append(out, p)
		}
		return nil
	})
	return out
}

// ============================================================
// 09 号 §三 机械 gate 8 / gate 9（2026-11-24 落地，规划见 docs/07_协作规范/09_交付审查机制.md §三）
// ============================================================

// fpStatusEnums：FP 状态七枚举（gate 8，来源 09 号 §三.8）——
// 四态 ✅ 已完成 / 🔨 进行中 / 📐 已设计待实施 / ⬜ 待设计（判据见 00_功能点总览 册头），
// 加 18 号全景梳理与 01_待办规划实际在用的 不立项 / 暂停 / 待确认。
// 枚举外自造状态词 = 状态漂移的入口（09 号 §一①「状态漂移」），直接 FAIL。
// 定长数组只读不改（Go 无 const 切片，这里按常量表对待——改枚举必须同步 09 号 §三.8）。
var fpStatusEnums = [...]string{"✅", "🔨", "📐", "⬜", "不立项", "暂停", "待确认"}

var (
	// fpIDExactRe：行首单元格是**完整** FP 编号（K-01 / LC-10，容忍加粗）。
	// 区别于 fpIDRe 的子串匹配——统计行「✅ 已完成」、生命周期矩阵行「立项/合同」不能被误当 FP 行。
	fpIDExactRe = regexp.MustCompile(`^\*{0,2}[A-Z]{1,4}-[0-9]+\*{0,2}$`)
	// fpLastCheckRe：册头「最后核对：YYYY-MM-DD」（半/全角冒号都认，与新鲜度检查同口径）。
	fpLastCheckRe = regexp.MustCompile(`最后核对[:：]\s*([0-9]{4}-[0-9]{2}-[0-9]{2})`)
	// tableDivRe：markdown 表头下的分隔行（|---|---|），有它才认上一行是表头。
	tableDivRe = regexp.MustCompile(`^\s*\|[-: |]+\|\s*$`)
)

// fpChangeRecordRel：17 号设计册变更记录（唯一登记处）相对 docs/ 的路径。
const fpChangeRecordRel = "10_项目过程/17_设计册变更记录.md"

// checkFpStatusEnum（gate 8，FAIL）：00_功能点总览与各域 01_功能点清单 的「状态」列
// 只允许七枚举（fpStatusEnums）；出现未知状态词 → FAIL。
// 看板暂不入列（09 号 §三.8 提到看板，但其状态词枚举尚未定稿，口径定了再扩进来）。
func checkFpStatusEnum(docs string) []string {
	var problems []string
	designBase := filepath.Join(docs, "08_功能设计")
	targets := []string{filepath.Join(designBase, "00_功能点总览.md")}
	for _, dom := range domainDirsOf(designBase) {
		targets = append(targets, filepath.Join(designBase, dom, "01_功能点清单.md"))
	}
	for _, t := range targets {
		b, err := os.ReadFile(t)
		if err != nil {
			continue // 缺文件由 FP 对账 / 命名检查兜底，不在这里重复报
		}
		rel, rerr := filepath.Rel(docs, t)
		if rerr != nil {
			rel = filepath.Base(t)
		}
		problems = append(problems, fpStatusEnumProblems(filepath.ToSlash(rel), string(b))...)
	}
	return problems
}

// fpStatusEnumProblems：扫一份 FP 文档里「表头含状态列 + 行首是 FP 编号」的表格行，
// 状态单元格（去加粗、去尾随括号注释后）必须与七枚举之一**完全相等**。
// 不用前缀匹配：状态词后缀的说明文字属于证据/备注，该写到相邻列——
// 塞进状态列正是长行堆积与状态漂移的起点（09 号 §一①）。
func fpStatusEnumProblems(rel, text string) []string {
	var problems []string
	lines := strings.Split(text, "\n")
	for i := 0; i+1 < len(lines); i++ {
		if !tableDivRe.MatchString(lines[i+1]) {
			continue
		}
		status := -1
		for j, h := range splitTableRow(lines[i]) {
			if h == "状态" {
				status = j
				break
			}
		}
		if status < 0 {
			continue
		}
		for j := i + 2; j < len(lines); j++ {
			cells := splitTableRow(lines[j])
			if cells == nil {
				break // 表格结束
			}
			if len(cells) <= status || !fpIDExactRe.MatchString(cells[0]) {
				continue
			}
			word := fpStatusWord(cells[status])
			if !fpStatusAllowed(word) {
				problems = append(problems, fmt.Sprintf(
					"FP 状态：%s %s 状态「%s」不在七枚举（✅/🔨/📐/⬜/不立项/暂停/待确认，09 号 §三.8）",
					rel, cells[0], strings.TrimSpace(cells[status])))
			}
		}
	}
	return problems
}

// fpStatusWord：从状态单元格取状态词——去加粗、去尾随括号注释（🔨（后端 ✅）→ 🔨）。
func fpStatusWord(cell string) string {
	s := strings.TrimSpace(strings.ReplaceAll(cell, "*", ""))
	if i := strings.IndexAny(s, "（("); i >= 0 {
		s = strings.TrimSpace(s[:i])
	}
	return s
}

// fpStatusAllowed：状态词是否在七枚举内。
func fpStatusAllowed(word string) bool {
	for _, e := range fpStatusEnums {
		if word == e {
			return true
		}
	}
	return false
}

// splitTableRow：把「| a | b |」拆成单元格（两端空白已去）；非表格行回 nil。
func splitTableRow(line string) []string {
	t := strings.TrimSpace(line)
	if len(t) < 2 || !strings.HasPrefix(t, "|") || !strings.HasSuffix(t, "|") {
		return nil
	}
	parts := strings.Split(t[1:len(t)-1], "|")
	for i := range parts {
		parts[i] = strings.TrimSpace(parts[i])
	}
	return parts
}

// checkChangeRecord（gate 9，WARN）：设计册册头「最后核对」相对 git HEAD 发生变更，
// 而 17 号当日没有该册的登记行 → 打 [warn] 警告，不计入失败数
// （09 号 §三.9：警告不阻断，先跑起来看噪声；误报多了修 gate 不删 gate）。
// 口径：与新鲜度检查一致，只看册头有「最后核对」行的文件；HEAD 无此册/无此行 = 新册，也算变更。
// 无 HEAD（空仓库/非 git 检出）无从对账，静默跳过——WARN gate 不因环境缺 git 而误伤。
func checkChangeRecord(root string) []string {
	if _, err := gitOutput(root, "rev-parse", "--verify", "HEAD"); err != nil {
		return nil
	}
	// git 输出的路径相对仓库根；RepoRoot（pom.xml 所在）可能只是仓库子目录——
	// 用 --show-prefix 直接拿「子目录前缀」（斜杠形、自带尾斜杠、仓库根为空），不自己做路径减法。
	prefix, err := gitOutput(root, "rev-parse", "--show-prefix")
	if err != nil {
		return nil
	}
	prefix = strings.TrimSpace(prefix)
	changed := changedMdUnder(root, prefix, "docs/08_功能设计")
	if len(changed) == 0 {
		return nil // 工作区相对 HEAD 没动过设计册，无登记义务
	}
	registered, ok := changeRecordTodayBooks(filepath.Join(root, "docs", fpChangeRecordRel), time.Now().Format("2006-01-02"))
	if !ok {
		return []string{"变更记录：缺 " + fpChangeRecordRel + "，当日登记无从对账（09 号 §三.9）"}
	}
	designBase := filepath.Join(root, "docs", "08_功能设计")
	var warns []string
	for _, f := range globMdUnder(designBase) {
		relToRoot, rerr := filepath.Rel(root, f)
		if rerr != nil || !changed[filepath.ToSlash(relToRoot)] {
			continue
		}
		b, err := os.ReadFile(f)
		if err != nil {
			continue
		}
		m := fpLastCheckRe.FindStringSubmatch(string(b))
		if m == nil {
			continue // 册头无「最后核对」行的不算设计册（与新鲜度检查同口径）
		}
		oldDate := gitHeadLastCheck(root, prefix+filepath.ToSlash(relToRoot))
		if oldDate == m[1] {
			continue // 最后核对未变，无登记义务
		}
		bookRel := strings.TrimSuffix(filepath.ToSlash(relToRoot), ".md")
		bookRel = strings.TrimPrefix(bookRel, "docs/08_功能设计/")
		if !changeRecordCovers(registered, bookRel) {
			oldShown := oldDate
			if oldShown == "" {
				oldShown = "无（HEAD 无此册或无最后核对行）"
			}
			warns = append(warns, fmt.Sprintf("变更记录：%s 最后核对 %s≠HEAD %s，17 号今日无该册登记行（09 号 §三.9）",
				bookRel, m[1], oldShown))
		}
	}
	return warns
}

// changedMdUnder：工作区相对 HEAD 变了（暂存/未暂存/新增未跟踪）的 dirRel 下文件，
// 返回「相对 RepoRoot 的斜杠路径」集合。两个来源都用 -z 拿 NUL 分隔输出——
// 路径含中文也不被 core.quotepath 转义成八进制，不用解引号。
// diff/ls-files 的输出基准统一为仓库根：diff 天然如此，ls-files 用 --full-name 对齐。
func changedMdUnder(root, prefix, dirRel string) map[string]bool {
	changed := map[string]bool{}
	absorb := func(out string, err error) {
		if err != nil {
			return // git 不可用等情况：当作无改动，交给其它检查兜底
		}
		for _, p := range strings.Split(out, "\x00") {
			p = strings.TrimPrefix(strings.TrimSpace(p), prefix)
			if p != "" {
				changed[p] = true
			}
		}
	}
	absorb(gitOutput(root, "diff", "HEAD", "--name-only", "-z", "--", dirRel))
	absorb(gitOutput(root, "ls-files", "--others", "--exclude-standard", "-z", "--full-name", "--", dirRel))
	return changed
}

// gitHeadLastCheck：取 HEAD 版本里该文件册头的「最后核对」日期；
// HEAD 无此文件（新册）或无此行 → ""。
func gitHeadLastCheck(root, repoPath string) string {
	out, err := gitOutput(root, "show", "HEAD:"+repoPath)
	if err != nil {
		return ""
	}
	m := fpLastCheckRe.FindStringSubmatch(out)
	if m == nil {
		return ""
	}
	return m[1]
}

// changeRecordTodayBooks：从 17 号解析「| 日期 | 册 | …」表格行，
// 返回日期列为 today 的行的「册」列内容。第二个返回值 false = 文件读不到（缺 17 号）。
func changeRecordTodayBooks(path, today string) ([]string, bool) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, false
	}
	var books []string
	dateRe := regexp.MustCompile(`^\*{0,2}[0-9]{4}-[0-9]{2}-[0-9]{2}\*{0,2}$`)
	for _, line := range strings.Split(string(b), "\n") {
		cells := splitTableRow(line)
		if len(cells) < 2 {
			continue
		}
		if !dateRe.MatchString(cells[0]) {
			continue // 表头/说明行/非当日行
		}
		if strings.TrimSpace(strings.ReplaceAll(cells[0], "*", "")) != today {
			continue
		}
		books = append(books, strings.TrimSuffix(cells[1], ".md"))
	}
	return books, true
}

// changeRecordCovers：17 号当日「册」列是否覆盖到这本册。
// 登记写法历史上既有裸册名（00_功能点总览）、也有带域前缀（lifecycle/04_…）、
// 还有全路径（docs/08_功能设计/01_…）与一行多册（总纲 + 02~11 十册）——
// 统一用「包含册相对路径或裸册名」判，宁可宽一点：这是 WARN gate，漏报比误报更糟。
func changeRecordCovers(cells []string, bookRel string) bool {
	base := filepath.Base(bookRel)
	for _, c := range cells {
		c = strings.TrimSpace(c)
		if c == "" {
			continue
		}
		if strings.Contains(c, bookRel) || strings.Contains(c, base) {
			return true
		}
	}
	return false
}
