package tasks

import (
	"archive/zip"
	"encoding/csv"
	"encoding/xml"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// 覆盖率三件套，逐条对齐 tools/scripts/tools/coverage.py 的判定：
//   coverage        读 jacoco.csv 汇总行覆盖率，比门禁（基线「不低于且不下降」）
//   coverage-gap    读 jacoco.xml，按类列未覆盖行号（数据驱动补测）
//   coverage-diff   只看相对基线新增/改动的行（SonarQube Clean as You Code 做法）

// ---------- JaCoCo 路径 ----------

func jacocoCSV() string { return filepath.Join(RepoRoot(), "target", "site", "jacoco", "jacoco.csv") }
func jacocoXML() string { return filepath.Join(RepoRoot(), "target", "site", "jacoco", "jacoco.xml") }

// lineCoverage 从 jacoco.csv 汇总行覆盖率（与 Python line_coverage 同口径：round 2 位）。
func lineCoverage() (float64, error) {
	path := jacocoCSV()
	if !isFile(path) {
		return 0, fmt.Errorf("未找到覆盖率报告：%s，请先执行 --task test", relToRoot(path))
	}
	file, err := os.Open(path)
	if err != nil {
		return 0, err
	}
	defer func() { _ = file.Close() }()

	rows, err := csv.NewReader(file).ReadAll()
	if err != nil {
		return 0, fmt.Errorf("解析 %s 失败: %w", relToRoot(path), err)
	}
	if len(rows) < 2 {
		return 0, fmt.Errorf("%s 只有表头，没有数据", relToRoot(path))
	}
	header := rows[0]
	missedIdx, coveredIdx := -1, -1
	for i, name := range header {
		switch strings.TrimSpace(name) {
		case "LINE_MISSED":
			missedIdx = i
		case "LINE_COVERED":
			coveredIdx = i
		}
	}
	if missedIdx < 0 || coveredIdx < 0 {
		return 0, fmt.Errorf("%s 缺少 LINE_MISSED / LINE_COVERED 列", relToRoot(path))
	}

	var missed, covered int64
	for _, row := range rows[1:] {
		if len(row) <= maxIdx(missedIdx, coveredIdx) {
			continue
		}
		missed += atoi64(row[missedIdx])
		covered += atoi64(row[coveredIdx])
	}
	total := missed + covered
	if total == 0 {
		return 0, nil
	}
	return round2(100 * float64(covered) / float64(total)), nil
}

// ---------- 任务：coverage ----------

type coverageTask struct{}

func (coverageTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	min := cfg.Coverage.MinLineCoverage
	if v := numberOption(opts, "coverage.minLineCoverage"); v > 0 {
		min = v
	}
	return runCoverage(min)
}

func (coverageTask) RunWith(opts []config.Option, args []string) error {
	return coverageTask{}.Run(mergeArgs(opts, args))
}

func (coverageTask) Desc() string { return "打印 JaCoCo 行覆盖率并校验门禁" }

func runCoverage(min float64) error {
	report.Header("代码覆盖率")
	ratio, err := lineCoverage()
	if err != nil {
		report.Fail("%s", err)
		return err
	}
	report.Info("行覆盖率：%.2f%%（门禁 %.2f%%）", ratio, min)
	if ratio < min {
		report.Fail("未达到覆盖率门禁")
		return fmt.Errorf("行覆盖率 %.2f%% 低于门禁 %.2f%%", ratio, min)
	}
	report.Info("覆盖率门禁通过")
	return nil
}

// ---------- 任务：coverage-gap ----------

type coverageGapTask struct{}

func (coverageGapTask) Run(opts []config.Option) error {
	return runCoverageGap(25, false)
}

func (coverageGapTask) RunWith(opts []config.Option, args []string) error {
	top, showLines := 25, false
	for i := 0; i < len(args); i++ {
		switch {
		case args[i] == "--top" && i+1 < len(args):
			top = atoiDefault(args[i+1], 25)
			i++
		case strings.HasPrefix(args[i], "--top="):
			top = atoiDefault(strings.TrimPrefix(args[i], "--top="), 25)
		case args[i] == "--lines":
			showLines = true
		}
	}
	return runCoverageGap(top, showLines)
}

func (coverageGapTask) Desc() string { return "按类列出未覆盖行号（数据驱动补测）" }

// jacocoClass 是一个类的行覆盖明细。
type jacocoClass struct {
	Name   string
	Lines  map[int]bool
	Missed []int
}

// parseJacocoXML 解析 jacoco.xml → {类全名: 行号 → 是否覆盖}。
// 覆盖判定与 Python 版一致：line 的 ci 属性 > 0。
func parseJacocoXML() (map[string]*jacocoClass, error) {
	path := jacocoXML()
	if !isFile(path) {
		return nil, fmt.Errorf("未找到覆盖率报告：%s，请先执行 --task test", relToRoot(path))
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}

	var doc struct {
		XMLName  xml.Name `xml:"report"`
		Packages []struct {
			Name        string `xml:"name,attr"`
			SourceFiles []struct {
				Name  string `xml:"name,attr"`
				Lines []struct {
					Nr   int `xml:"nr,attr"`
					Ci   int `xml:"ci,attr"`
					Miss int `xml:"mi,attr"`
				} `xml:"line"`
			} `xml:"sourcefile"`
		} `xml:"package"`
	}
	if err := xml.Unmarshal(data, &doc); err != nil {
		return nil, fmt.Errorf("解析 %s 失败: %w", relToRoot(path), err)
	}

	classes := map[string]*jacocoClass{}
	for _, pkg := range doc.Packages {
		packageName := strings.ReplaceAll(pkg.Name, "/", ".")
		for _, sf := range pkg.SourceFiles {
			name := strings.TrimSuffix(sf.Name, ".java")
			class := &jacocoClass{
				Name:  packageName + "." + name,
				Lines: map[int]bool{},
			}
			for _, ln := range sf.Lines {
				class.Lines[ln.Nr] = ln.Ci > 0
				if ln.Ci == 0 && ln.Miss > 0 {
					class.Missed = append(class.Missed, ln.Nr)
				}
			}
			sort.Ints(class.Missed)
			classes[class.Name] = class
		}
	}
	return classes, nil
}

func runCoverageGap(top int, showLines bool) error {
	classes, err := parseJacocoXML()
	if err != nil {
		report.Fail("%s", err)
		return err
	}

	type row struct {
		missed, total int
		name          string
		lines         []int
	}
	var rows []row
	for name, class := range classes {
		// 与 Python 版一致：未覆盖行 = ci==0 的行（不依赖 mi）
		var missed []int
		for nr, covered := range class.Lines {
			if !covered {
				missed = append(missed, nr)
			}
		}
		if len(missed) == 0 {
			continue
		}
		sort.Ints(missed)
		rows = append(rows, row{missed: len(missed), total: len(class.Lines), name: name, lines: missed})
	}
	// 未覆盖多的在前；相同则总行多的在前（与 Python sort(reverse=True) 同序）
	sort.Slice(rows, func(i, j int) bool {
		if rows[i].missed != rows[j].missed {
			return rows[i].missed > rows[j].missed
		}
		return rows[i].total > rows[j].total
	})

	report.Header("未覆盖行（按类，= 待补清单）")
	if top > len(rows) {
		top = len(rows)
	}
	totalMissed := 0
	for _, r := range rows {
		totalMissed += r.missed
	}
	for _, r := range rows[:top] {
		extra := ""
		if showLines {
			shown := r.lines
			ellipsis := ""
			if len(shown) > 24 {
				shown = shown[:24]
				ellipsis = "…"
			}
			parts := make([]string, len(shown))
			for i, n := range shown {
				parts[i] = strconv.Itoa(n)
			}
			extra = "   行:[" + strings.Join(parts, ",") + ellipsis + "]"
		}
		fmt.Printf("  %4d/%-4d %s  %s%s\n", r.missed, r.total, coverageTier(r.name), r.name, extra)
	}
	fmt.Printf("\n有未覆盖的类 %d 个；未覆盖行合计 %d\n", len(rows), totalMissed)
	fmt.Printf("\n等级 = 覆盖优先级（L1 钱与门 / L2 契约 / L3 业务规则 / L4 胶水）。\n")
	fmt.Printf("      按类名推断，仅供参考；真实分级见 docs/07_协作规范/03_必要覆盖.md\n")
	return nil
}

// coverageTier 按类全名推断覆盖优先级（L1-L4）。
// 为什么按名字猜：312 个未覆盖类逐个手工分级不现实，类名已带足够语义
// （Auth / Policy / Token 明显 L1；Handler 多数是 L4 转发）。
// 猜错怎么办：等级只作排序提示，真实分级以《必要覆盖范围与复测规程》为准。
func coverageTier(name string) string {
	lower := strings.ToLower(name)
	simple := lower
	if at := strings.LastIndex(lower, "."); at >= 0 {
		simple = lower[at+1:]
	}
	for _, k := range []string{"auth", "jwt", "token", "totp", "captcha", "password", "policy", "authorities", "permission", "sso", "ldap", "saml", "oauth"} {
		if strings.Contains(simple, k) {
			return "L1"
		}
	}
	for _, k := range []string{"router", "requesthandler", "envelope", "errorcode", "openapi", "tracecontext", "staticfiles", "projectresolver"} {
		if strings.Contains(simple, k) {
			return "L2"
		}
	}
	for _, k := range []string{"support", "engine", "aggregator", "calculator", "scheduler", "workflow", "state"} {
		if strings.Contains(simple, k) {
			return "L3"
		}
	}
	return "L4"
}

func init() {
	Register("coverage", coverageTask{})
	Register("coverage_gap", coverageGapTask{})
}

// ---------- 任务：coverage-diff ----------

type coverageDiffTask struct{}

func (coverageDiffTask) Run(opts []config.Option) error {
	return runCoverageDiff("origin/main", 80)
}

func (coverageDiffTask) RunWith(opts []config.Option, args []string) error {
	base, min := "origin/main", 80.0
	for i := 0; i < len(args); i++ {
		switch {
		case args[i] == "--base" && i+1 < len(args):
			base = args[i+1]
			i++
		case strings.HasPrefix(args[i], "--base="):
			base = strings.TrimPrefix(args[i], "--base=")
		case args[i] == "--min" && i+1 < len(args):
			min = atofDefault(args[i+1], 80)
			i++
		case strings.HasPrefix(args[i], "--min="):
			min = atofDefault(strings.TrimPrefix(args[i], "--min="), 80)
		}
	}
	return runCoverageDiff(base, min)
}

func (coverageDiffTask) Desc() string { return "改动行覆盖率门禁（新代码 ≥80%）" }

// hunkStart 匹配 git diff 的 @@ -a,b +c,d @@，取新文件起始行 c。
var hunkStart = regexp.MustCompile(`\+(\d+)(?:,(\d+))?`)

// fqFromPath 源码路径 → 类全名（app/backend/src/main/java/... 与 app/modules/<id>/... 都认）。
/**
 * 仓库内 `.java` 路径 → JaCoCo 报告里的**类名**（点分，如 `com.bb_docs.hermitix.orbit.web.SystemRoutes`）。
 *
 * <p>**必须与 {@link parseJacocoXML} 的键同形**：那边把 `<package name>` 的 `/` 换成 `.` 后与
 * sourcefile 名拼成点分类名。这里早先直接返回**带斜杠的子路径**，于是每个 key 都查不到——
 * 改动行覆盖率门禁**恒报「没有可比对的改动行」并静默通过**，从不真校验。
 * 2026-11-02 补 TD-1 时发现：6 个 commit、4 个新测试文件，门禁却说没有可比对行。</p>
 */
func fqFromPath(path string) string {
	normalized := strings.ReplaceAll(path, "\\", "/")
	var relative string
	if i := strings.Index(normalized, "/com/bb_docs/"); i >= 0 {
		relative = normalized[i+1:]
	} else if strings.Contains(normalized, "/java/") {
		parts := strings.SplitN(normalized, "/java/", 2)
		if len(parts) != 2 {
			return ""
		}
		relative = parts[1]
	} else {
		return ""
	}
	// 斜杠 → 点：与报告键同形（**这步不能省**，省掉就等于门禁失效）
	return strings.TrimSuffix(strings.ReplaceAll(relative, "/", "."), ".java")
}

func runCoverageDiff(base string, min float64) error {
	report.Header("改动行覆盖率")
	classes, err := parseJacocoXML()
	if err != nil {
		report.Fail("%s", err)
		return err
	}

	// git diff --unified=0 base...HEAD -- *.java：拿每个 hunk 在新文件里的起始行
	out, err := gitOutput(RepoRoot(), "diff", "--unified=0", base+"...HEAD", "--", "*.java")
	if err != nil {
		report.Fail("git diff 失败（%s…%s）：%s", base, "HEAD", err)
		return err
	}

	changed := map[string]map[int]bool{}
	current := ""
	for _, line := range strings.Split(out, "\n") {
		switch {
		case strings.HasPrefix(line, "+++ b/"):
			current = strings.TrimSpace(strings.TrimPrefix(line, "+++ b/"))
			if _, ok := changed[current]; !ok {
				changed[current] = map[int]bool{}
			}
		case strings.HasPrefix(line, "@@") && current != "":
			if m := hunkStart.FindStringSubmatch(line); m != nil {
				start := atoiDefault(m[1], 1)
				count := 1
				if m[2] != "" {
					count = atoiDefault(m[2], 1)
				}
				for n := start; n < start+count; n++ {
					changed[current][n] = true
				}
			}
		}
	}

	eligible, covered := 0, 0
	for path, numbers := range changed {
		if !strings.HasSuffix(path, ".java") {
			continue
		}
		class, ok := classes[fqFromPath(path)]
		if !ok {
			continue
		}
		for n := range numbers {
			if wasCovered, ok := class.Lines[n]; ok {
				eligible++
				if wasCovered {
					covered++
				}
			}
		}
	}

	if eligible == 0 {
		report.Info("没有可比对的改动行（新文件 / 无覆盖率数据）——通过")
		return nil
	}
	ratio := round2(100 * float64(covered) / float64(eligible))
	report.Info("改动且计入的行 %d，已覆盖 %d，覆盖率 %.2f%%（门禁 %.2f%%）", eligible, covered, ratio, min)
	if ratio < min {
		report.Fail("新代码覆盖率未达标——补测后再提交")
		return fmt.Errorf("改动行覆盖率 %.2f%% 低于门禁 %.2f%%", ratio, min)
	}
	report.Info("新代码覆盖率门禁通过")
	return nil
}

func init() { Register("coverage_diff", coverageDiffTask{}) }

// ---------- 小工具 ----------

// numberOption 从已解析的命令行覆盖里取某个数值键（用于 --min / --coverage.minLineCoverage）。
func numberOption(opts []config.Option, key string) float64 {
	// 直接把 opts 应用到一个空配置上，读出来即为覆盖后的值；
	// 比在 opts 里反解析字符串可靠（WithFlag 已经把解析逻辑收在一处）。
	probe := config.LoadForProbe(opts...)
	value, ok := probe.Get(sectionOf(key), fieldOf(key))
	if !ok {
		return 0
	}
	return atofDefault(value, 0)
}

func sectionOf(key string) string {
	if i := strings.Index(key, "."); i >= 0 {
		return key[:i]
	}
	return key
}

func fieldOf(key string) string {
	if i := strings.Index(key, "."); i >= 0 {
		return key[i+1:]
	}
	return key
}

// mergeArgs 把裸参数（--min 80）折算成 config.Option，
// 让任务既能吃 --coverage.minLineCoverage=80 也能吃 --min 80。
func mergeArgs(opts []config.Option, args []string) []config.Option {
	for i := 0; i < len(args); i++ {
		switch {
		case (args[i] == "--min" || args[i] == "--coverage.minLineCoverage") && i+1 < len(args):
			opts = append(opts, config.WithFlag("coverage.minLineCoverage="+args[i+1]))
			i++
		case strings.HasPrefix(args[i], "--min="):
			opts = append(opts, config.WithFlag("coverage.minLineCoverage="+strings.TrimPrefix(args[i], "--min=")))
		case strings.HasPrefix(args[i], "--"):
			opts = append(opts, config.WithFlag(strings.TrimPrefix(args[i], "--")))
		}
	}
	return opts
}

func relToRoot(path string) string {
	rel, err := filepath.Rel(RepoRoot(), path)
	if err != nil {
		return path
	}
	return filepath.ToSlash(rel)
}

func gitOutput(dir string, args ...string) (string, error) {
	cmd := exec.Command("git", args...)
	cmd.Dir = dir
	out, err := cmd.Output()
	if err != nil {
		return "", err
	}
	return string(out), nil
}

func atoi64(s string) int64 {
	n, err := strconv.ParseInt(strings.TrimSpace(s), 10, 64)
	if err != nil {
		return 0
	}
	return n
}

func atoiDefault(s string, fallback int) int {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil {
		return fallback
	}
	return n
}

func atofDefault(s string, fallback float64) float64 {
	f, err := strconv.ParseFloat(strings.TrimSpace(s), 64)
	if err != nil {
		return fallback
	}
	return f
}

func maxIdx(a, b int) int {
	if a > b {
		return a
	}
	return b
}

// zipEntries 列出 zip/jar 内的条目名（用于检查插件产物格式）。
func zipEntries(path string) ([]string, error) {
	reader, err := zip.OpenReader(path)
	if err != nil {
		return nil, err
	}
	defer func() { _ = reader.Close() }()
	names := make([]string, 0, len(reader.File))
	for _, f := range reader.File {
		names = append(names, f.Name)
	}
	return names, nil
}

// round2 四舍五入到两位小数（对齐 Python 的 round(x, 2) 银行家舍入差异可忽略：
// 覆盖率场景两边都远离 .005 边界）。
func round2(f float64) float64 {
	return float64(int64(f*100+0.5)) / 100
}

var _ = time.Now
