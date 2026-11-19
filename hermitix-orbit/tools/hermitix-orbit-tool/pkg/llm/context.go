// Package llm 提供「辅助大模型开发当前项目」的能力。
//
// 核心是 EmitContext：导出**脱敏后**的项目上下文快照。大模型在对话开头读它，
// 就能按真实的仓库结构、接口清单、端口与路径行动，而不是背硬编码或凭猜测。
package llm

import (
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
)

// Context 是脱敏后的项目上下文快照。
type Context struct {
	GeneratedAt string     `json:"generatedAt"` // 快照生成时间
	RepoRoot    string     `json:"repoRoot"`    // 仓库根目录绝对路径
	Profile     string     `json:"profile"`     // 当前 profile
	Config      ConfigView `json:"config"`      // 脱敏配置（不含口令）
	Directory   DirView    `json:"directory"`   // 目录结构
	Plugins     []Plugin   `json:"plugins"`     // 插件清单摘要（含接口）
	Interfaces  []Face     `json:"interfaces"`  // 全部接口（打平，便于大模型直接查）
	Coverage    CovView    `json:"coverage"`    // 覆盖率现状
	Git         GitView    `json:"git"`         // 分支与最近提交
	Norms       []string   `json:"norms"`       // 必须遵守的规范要点
}

// ConfigView 只含非敏感配置。
type ConfigView struct {
	AppBaseURL      string  `json:"appBaseUrl"`
	AppPort         int     `json:"appPort"`
	JarPath         string  `json:"jarPath"`
	JavaHome        string  `json:"javaHome"`
	MavenHome       string  `json:"mavenHome"`
	MinLineCoverage float64 `json:"minLineCoverage"`
	LLMUsageLog     string  `json:"llmUsageLog"`
}

type DirView struct {
	Docs        []string `json:"docs"`        // docs/ 下的文档
	Scripts     []string `json:"scripts"`     // scripts/ 下的工具
	MainSources []string `json:"mainSources"` // app/backend/src/main/java 下的内核源码
	PluginDirs  []string `json:"pluginDirs"`  // app/plugins/ 下的插件目录
	ConfigFiles []string `json:"configFiles"` // 配置文件
}

// Face 是一条接口（打平 plugin.json 的 api 段）。
type Face struct {
	Plugin     string `json:"plugin"`     // 所属插件 id
	Method     string `json:"method"`     // GET / POST / PUT / DELETE
	Path       string `json:"path"`       // 完整路径
	Permission string `json:"permission"` // 所需权限点（空 = 登录即可）
	Projected  bool   `json:"projected"`  // 是否项目级路径（前端会自动加 /projects/{slug}/{type} 前缀）
}

// Plugin 是一个插件的清单摘要。
type Plugin struct {
	ID          string   `json:"id"`
	Name        string   `json:"name"`
	Version     string   `json:"version"`
	Permissions []string `json:"permissions"`
	MenuTitles  []string `json:"menuTitles"`
	APICount    int      `json:"apiCount"`

	// manifest 不序列化输出，仅用于派生接口清单
	manifest pluginManifest `json:"-"`
}

type CovView struct {
	Baseline      float64 `json:"baseline"` // 门禁基线
	Actual        float64 `json:"actual"`   // 实测（无报告时为 -1）
	Note          string  `json:"note"`
	LowestClasses []Class `json:"lowestClasses"` // 未覆盖最多的类（待补清单）
}

type Class struct {
	Name        string `json:"name"`
	MissedLines int    `json:"missedLines"`
	TotalLines  int    `json:"totalLines"`
}

type GitView struct {
	CurrentBranch string   `json:"currentBranch"`
	RecentCommits []string `json:"recentCommits"`
	WorktreeDirty bool     `json:"worktreeDirty"`
}

// Norms 是该项目必须遵守的规范要点（来源 docs/05_开发指南/05_代码规范.md）。
func Norms() []string {
	return []string{
		"SQL 必须外置到 sql/*.sql，源码不含 SQL 字面量（compliance 自检强制）",
		"建表只建不改：新增字段走 *_ext 扩展表，不 ALTER 已存在的表",
		"单文件源码不超过 500 行（内核与 scripts 强制）",
		"菜单名一律四个汉字，重命名/增删菜单项前先确认",
		"权限点 scope：PLATFORM（平台级）/ PROJECT（项目级），项目角色只能拿 PROJECT 级",
		"后端不写权限判断：权限在 plugin.json 的 api[].permission 声明，由内核统一校验",
		"代码必须带中文类级注释",
		"新增/修改的源码要先 commit 再继续，不允许长时间裸奔在工作区",
	}
}

// EmitContext 生成并打印上下文快照。format 支持 json（默认）与 markdown。
func EmitContext(cfg *config.Config, format string) error {
	ctx := Build(cfg)
	switch format {
	case "markdown", "md":
		fmt.Print(renderMarkdown(ctx))
	case "json", "":
		out, err := json.MarshalIndent(ctx, "", "  ")
		if err != nil {
			return err
		}
		fmt.Println(string(out))
	default:
		return fmt.Errorf("不支持的输出格式：%s（可用：json / markdown）", format)
	}
	return nil
}

// Build 采集项目上下文。
func Build(cfg *config.Config) Context {
	root := RepoRoot()
	profile := cfg.Profile
	if profile == "" {
		profile = "dev"
	}

	ctx := Context{
		GeneratedAt: time.Now().Format("2006-01-02 15:04:05"),
		RepoRoot:    root,
		Profile:     profile,
		Config: ConfigView{
			AppBaseURL:      cfg.App.BaseURL,
			AppPort:         cfg.App.Port,
			JarPath:         cfg.App.JarPath,
			JavaHome:        cfg.Build.JavaHome,
			MavenHome:       cfg.Build.MavenHome,
			MinLineCoverage: cfg.Coverage.MinLineCoverage,
			LLMUsageLog:     cfg.LLM.UsageLog,
		},
		Directory: DirView{
			Docs:        listFiles(root, "docs"),
			MainSources: listFiles(root, "app/backend/src/main/java"),
			ConfigFiles: existingFiles(root,
				"pom.xml", "Dockerfile", "docker-compose.yml", ".gitignore",
				"config/defaults.yaml", "config/local.yaml"),
		},
		Norms: Norms(),
	}

	for _, pluginRoot := range cfg.Project.PluginDirs {
		for _, dir := range listDirs(root, pluginRoot) {
			ctx.Directory.PluginDirs = append(ctx.Directory.PluginDirs, dir)
			plugin := readPlugin(root, filepath.Join(pluginRoot, dir))
			if plugin != nil {
				ctx.Plugins = append(ctx.Plugins, *plugin)
				for _, api := range plugin.APIs() {
					ctx.Interfaces = append(ctx.Interfaces, api)
				}
			}
		}
	}
	// 没有配置任何插件目录 = 本项目无插件机制；Plugins 保持空（JSON 里即空数组），
	// 调用方据此判定「不是漏扫，而是本来就没有」
	if len(cfg.Project.PluginDirs) == 0 {
		ctx.Plugins = []Plugin{}
	}
	sort.Slice(ctx.Plugins, func(i, j int) bool { return ctx.Plugins[i].ID < ctx.Plugins[j].ID })
	sort.Slice(ctx.Interfaces, func(i, j int) bool { return ctx.Interfaces[i].Path < ctx.Interfaces[j].Path })

	ctx.Coverage = readCoverage(root, cfg.Coverage.MinLineCoverage)
	ctx.Git = readGit(root)
	return ctx
}

// ---------- 插件清单 ----------

type pluginManifest struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Version     string `json:"version"`
	Permissions []struct {
		Code string `json:"code"`
		Name string `json:"name"`
	} `json:"permissions"`
	Menus []struct {
		Title string `json:"title"`
	} `json:"menus"`
	API []struct {
		Method     string `json:"method"`
		Path       string `json:"path"`
		Permission string `json:"permission"`
	} `json:"api"`
}

// readPlugin 读一个插件的 plugin.json。
// readPlugin 读一个插件目录（relPath 形如 "app/plugins/defect"）下的 plugin.json。
func readPlugin(root, relPath string) *Plugin {
	path := filepath.Join(root, relPath, "plugin.json")
	data, err := os.ReadFile(path)
	if err != nil {
		return nil
	}
	var m pluginManifest
	if err := json.Unmarshal(data, &m); err != nil {
		return nil
	}
	id := m.ID
	if id == "" {
		id = filepath.Base(relPath)
	}
	p := &Plugin{ID: id, Name: m.Name, Version: m.Version, APICount: len(m.API)}
	for _, perm := range m.Permissions {
		p.Permissions = append(p.Permissions, perm.Code)
	}
	for _, menu := range m.Menus {
		p.MenuTitles = append(p.MenuTitles, menu.Title)
	}
	p.manifest = m
	return p
}

// APIs 把清单里的 api 段打平为接口列表（供大模型直接查）。
func (p Plugin) APIs() []Face {
	if len(p.manifest.API) == 0 {
		return nil
	}
	out := make([]Face, 0, len(p.manifest.API))
	for _, api := range p.manifest.API {
		out = append(out, Face{
			Plugin:     p.ID,
			Method:     api.Method,
			Path:       api.Path,
			Permission: api.Permission,
			Projected:  strings.Contains(api.Path, "{projectSlug}"),
		})
	}
	return out
}

// ---------- 采集辅助 ----------

// RepoRoot 向上查找含 pom.xml 或 go.mod 的目录。
func RepoRoot() string {
	wd, err := os.Getwd()
	if err != nil {
		return "."
	}
	dir := wd
	for i := 0; i < 8; i++ {
		if exists(filepath.Join(dir, "pom.xml")) || exists(filepath.Join(dir, "go.mod")) {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return wd
}

func exists(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}

func listFiles(root, rel string) []string {
	base := filepath.Join(root, rel)
	entries, err := os.ReadDir(base)
	if err != nil {
		return nil
	}
	var out []string
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		out = append(out, filepath.ToSlash(filepath.Join(rel, e.Name())))
	}
	sort.Strings(out)
	return out
}

func listDirs(root, rel string) []string {
	base := filepath.Join(root, rel)
	entries, err := os.ReadDir(base)
	if err != nil {
		return nil
	}
	var out []string
	for _, e := range entries {
		if e.IsDir() {
			out = append(out, e.Name())
		}
	}
	sort.Strings(out)
	return out
}

func existingFiles(root string, relatives ...string) []string {
	var out []string
	for _, rel := range relatives {
		if exists(filepath.Join(root, rel)) {
			out = append(out, rel)
		}
	}
	return out
}

// readCoverage 读 JaCoCo 汇总行覆盖率。
func readCoverage(root string, baseline float64) CovView {
	view := CovView{Baseline: baseline, Actual: -1, Note: "未找到 JaCoCo 报告（先执行 mvn test 或 --task test）"}
	csvPath := filepath.Join(root, "target", "site", "jacoco", "jacoco.csv")
	data, err := os.ReadFile(csvPath)
	if err != nil {
		return view
	}
	lines := strings.Split(string(data), "\n")
	if len(lines) < 2 {
		return view
	}
	header := strings.Split(lines[0], ",")
	coveredIdx, missedIdx, classIdx := -1, -1, -1
	for i, h := range header {
		switch strings.TrimSpace(h) {
		case "LINE_COVERED":
			coveredIdx = i
		case "LINE_MISSED":
			missedIdx = i
		case "CLASS":
			classIdx = i
		}
	}
	if coveredIdx < 0 || missedIdx < 0 {
		return view
	}
	var classes []Class
	totalCovered, totalMissed := 0.0, 0.0
	for _, line := range lines[1:] {
		if strings.TrimSpace(line) == "" {
			continue
		}
		cols := strings.Split(line, ",")
		if len(cols) <= max(coveredIdx, missedIdx) {
			continue
		}
		covered := atofDefault(cols[coveredIdx], 0)
		missed := atofDefault(cols[missedIdx], 0)
		totalCovered += covered
		totalMissed += missed
		if classIdx >= 0 && len(cols) > classIdx && missed > 0 {
			fqcn := strings.Trim(cols[classIdx], `"`)
			classes = append(classes, Class{
				Name:        shortName(fqcn),
				MissedLines: int(missed),
				TotalLines:  int(covered + missed),
			})
		}
	}
	if totalCovered+totalMissed > 0 {
		view.Actual = 100 * totalCovered / (totalCovered + totalMissed)
		view.Note = fmt.Sprintf("行覆盖率 %.2f%%（门禁 %.2f%%）", view.Actual, baseline)
	}
	sort.Slice(classes, func(i, j int) bool {
		if classes[i].MissedLines != classes[j].MissedLines {
			return classes[i].MissedLines > classes[j].MissedLines
		}
		return classes[i].TotalLines-classes[i].MissedLines > classes[j].TotalLines-classes[j].MissedLines
	})
	if len(classes) > 10 {
		classes = classes[:10]
	}
	view.LowestClasses = classes
	return view
}

func shortName(fqcn string) string {
	if i := strings.LastIndex(fqcn, "."); i >= 0 {
		return fqcn[i+1:]
	}
	return fqcn
}

func atofDefault(s string, fallback float64) float64 {
	s = strings.TrimSpace(s)
	if s == "" {
		return fallback
	}
	var n float64
	var fracScale float64
	var inFrac bool
	_, err := fmt.Sscanf(strings.ReplaceAll(s, ",", ""), "%g", &n)
	if err == nil {
		return n
	}
	for _, r := range s {
		switch {
		case r >= '0' && r <= '9':
			if inFrac {
				fracScale *= 10
				n += float64(r-'0') / fracScale
			} else {
				n = n*10 + float64(r-'0')
			}
		case r == '.':
			inFrac = true
			fracScale = 1
		default:
			return fallback
		}
	}
	return n
}

func max(a, b int) int {
	if a > b {
		return a
	}
	return b
}

// readGit 采集分支、最近提交与工作区状态。
func readGit(root string) GitView {
	view := GitView{}
	if out, err := git(root, "branch", "--show-current"); err == nil {
		view.CurrentBranch = strings.TrimSpace(out)
	}
	if out, err := git(root, "log", "--oneline", "-10"); err == nil {
		for _, line := range strings.Split(strings.TrimSpace(out), "\n") {
			if line != "" {
				view.RecentCommits = append(view.RecentCommits, line)
			}
		}
	}
	if out, err := git(root, "status", "--porcelain"); err == nil {
		view.WorktreeDirty = strings.TrimSpace(out) != ""
	}
	return view
}

func git(dir string, args ...string) (string, error) {
	cmd := exec.Command("git", args...)
	cmd.Dir = dir
	out, err := cmd.Output()
	if err != nil {
		return "", err
	}
	return string(out), nil
}

// ---------- Markdown 渲染 ----------

func renderMarkdown(ctx Context) string {
	var b strings.Builder
	b.WriteString("# hermitix-orbit 项目上下文快照（脱敏）\n\n")
	fmt.Fprintf(&b, "生成时间：%s　profile：`%s`\n\n", ctx.GeneratedAt, ctx.Profile)

	b.WriteString("## 仓库\n\n")
	fmt.Fprintf(&b, "- 根目录：`%s`\n", ctx.RepoRoot)
	fmt.Fprintf(&b, "- 当前分支：`%s`；工作区%s\n", ctx.Git.CurrentBranch,
		map[bool]string{true: "**有未提交改动**", false: "干净"}[ctx.Git.WorktreeDirty])
	b.WriteString("\n## 生效配置（脱敏，口令不输出）\n\n")
	fmt.Fprintf(&b, "- 被辅助系统：`%s`（端口 %d）\n", ctx.Config.AppBaseURL, ctx.Config.AppPort)
	fmt.Fprintf(&b, "- JDK：`%s`\n- Maven：`%s`\n", ctx.Config.JavaHome, ctx.Config.MavenHome)
	fmt.Fprintf(&b, "- 打包产物：`%s`\n- 覆盖率门禁：%.2f%%\n", ctx.Config.JarPath, ctx.Config.MinLineCoverage)

	b.WriteString("\n## 覆盖率\n\n")
	fmt.Fprintf(&b, "%s\n", ctx.Coverage.Note)
	if len(ctx.Coverage.LowestClasses) > 0 {
		b.WriteString("\n未覆盖最多的类（待补清单）：\n\n")
		b.WriteString("| 类 | 未覆盖行 | 总行 |\n|---|---|---|\n")
		for _, c := range ctx.Coverage.LowestClasses {
			fmt.Fprintf(&b, "| %s | %d | %d |\n", c.Name, c.MissedLines, c.TotalLines)
		}
	}

	fmt.Fprintf(&b, "\n## 插件（%d 个）\n\n", len(ctx.Plugins))
	for _, p := range ctx.Plugins {
		fmt.Fprintf(&b, "- **%s**（`%s` v%s）——%d 个接口\n", p.Name, p.ID, p.Version, p.APICount)
	}

	fmt.Fprintf(&b, "\n## 接口清单（%d 条）\n\n", len(ctx.Interfaces))
	b.WriteString("| 插件 | 方法 | 路径 | 权限点 |\n|---|---|---|---|\n")
	for _, f := range ctx.Interfaces {
		perm := f.Permission
		if perm == "" {
			perm = "（登录即可）"
		}
		fmt.Fprintf(&b, "| %s | %s | `%s` | %s |\n", f.Plugin, f.Method, f.Path, perm)
	}

	b.WriteString("\n## 最近提交\n\n")
	for _, c := range ctx.Git.RecentCommits {
		fmt.Fprintf(&b, "- %s\n", c)
	}

	b.WriteString("\n## 规范要点（必须遵守）\n\n")
	for _, n := range ctx.Norms {
		fmt.Fprintf(&b, "- %s\n", n)
	}
	b.WriteString("\n")
	return b.String()
}
