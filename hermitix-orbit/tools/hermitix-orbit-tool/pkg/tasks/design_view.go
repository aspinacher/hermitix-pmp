// design_view：把「方案设计」渲染成**自包含、离线、可交互**的 HTML 小工具，
// 供人快速看清「每个业务场景的 菜单 / 页面 / 接口 / 表 / 术语 / 流程 / 理由」。
//
// 定位：辅助**理解方案**，不参与功能链路。数据全部取自仓库真值（不是重写的文档）：
//   - app/plugins/*/plugin.json   —— 菜单 / 前端页面路由 / api（方法/路径/处理器/权限）
//   - app/plugins/*/db/schema-*.sql —— 各插件的表与列
//   - app/backend/src/main/java/**/*Routes.java —— 内核接口（router.add）
//   - docs/08_设计文档/NN_*.md —— 目录下**全部设计正文**（00_索引 与 90_输入稿 除外；
//     现为 01–17 共 17 篇，动态读取：新增册无需改本工具）
//     —— 每个设计文档的「## 」章节（叙述：术语 / 流程 / 功能点 / 理由）
//
// 设计文档缺失不静默返回空：nav 空了看不出是「文件被挪走」还是「本来没内容」。
//
// 产物：target/design-view/index.html（可重建、不入库；双击即看，无需联网/无需服务）。
package tasks

import (
	_ "embed"
	"encoding/json"
	"fmt"
	"html"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

type designViewTask struct{}

func (designViewTask) Run(opts []config.Option) error { return runDesignView(opts, nil) }
func (designViewTask) RunWith(opts []config.Option, args []string) error {
	// --serve：只读静态服务（容器里跑，不渲染）
	if hasFlag(args, "--serve") {
		addr := flagValue(args, "--addr")
		if addr == "" {
			addr = ":8090"
		}
		dir := flagValue(args, "--dir")
		if dir == "" {
			dir = filepath.Join(RepoRoot(), "target", "design-view")
		}
		return serveDesignDir(dir, addr)
	}
	if err := runDesignView(opts, args); err != nil {
		return err
	}
	// --deploy：渲染后交叉编译 linux 版 + 装钩子 + 起 design 服务
	if hasFlag(args, "--deploy") {
		return deployDesignView(RepoRoot())
	}
	// --install-hook：把 post-commit 钩子装到 .git/hooks/
	if hasFlag(args, "--install-hook") {
		return installDesignHook(RepoRoot())
	}
	return nil
}
func (designViewTask) Desc() string {
	return "把方案设计渲染成自包含可交互 HTML → target/design-view/index.html（--serve 只读服务；--deploy 起容器）"
}

func init() { Register("design_view", designViewTask{}) }

// ---------------- 模型（→ JSON → 内嵌 HTML） ----------------

type dvMenu struct {
	Title, Path, Parent string
	Order               int
}
type dvPage struct {
	Title, Path, Key string
	Platform         bool
}
type dvAPI struct {
	Method, Path, Handler, Perm string
}
type dvTable struct {
	Name string
	Cols []string
}
type dvPlugin struct {
	ID, Name string
	Menus    []dvMenu
	Pages    []dvPage
	APIs     []dvAPI
	Tables   []dvTable
}
type dvScenario struct {
	Title   string
	HTML    string
	Plugins []string
	Menus   []dvMenu
	Pages   []dvPage
	APIs    []dvAPI
	Tables  []dvTable
}
type dvModel struct {
	GeneratedAt  string
	Repo         string
	KernelAPIs   []dvAPI
	LeftKeys     []string
	Scenarios    []dvScenario
	Menus        []dvMenuItem
	Plugins      []dvPluginInfo
	PendingPages []dvPageItem
	Pages        []dvProtoPage
	PluginCount  int
	TableCount   int
	TotalAPIs    int
}

// ---------------- 采集 ----------------

var reCreateTable = regexp.MustCompile(`(?is)create table if not exists\s+(\w+)\s*\((.*?)\)`)
var reColumn = regexp.MustCompile(`(?m)^\s*([a-z_][a-z0-9_]*)\s+[a-z]`)
var reHostRoute = regexp.MustCompile(`router\.add(?:Public)?\("(GET|POST|PUT|DELETE|PATCH)",\s*"([^"]+)"`)
var reBacktickID = regexp.MustCompile("`([a-z][a-z0-9-]+)`")

func runDesignView(opts []config.Option, args []string) error {
	if _, err := config.Load(opts...); err != nil {
		return err
	}
	root := RepoRoot()
	outDir := filepath.Join(root, "target", "design-view")
	if v := flagValue(args, "--out"); v != "" {
		outDir = v
	}

	plugins, err := loadPlugins(filepath.Join(root, "app", "plugins"))
	if err != nil {
		return err
	}
	designDir := filepath.Join(root, "docs", "08_设计文档")
	scenarios, err := loadDesignDocs(designDir, plugins)
	if err != nil {
		return err
	}
	m := dvModel{
		GeneratedAt: time.Now().Format("2006-01-02 15:04"),
		Repo:        root,
		KernelAPIs:  loadHostRoutes(filepath.Join(root, "app", "backend", "src", "main", "java")),
		Scenarios:   scenarios,
		PluginCount: len(plugins),
	}
	m.LeftKeys = []string{"pm", "defect", "docs", "mock", "ops", "policy", "settings"}
	for _, p := range plugins {
		m.TableCount += len(p.Tables)
		m.TotalAPIs += len(p.APIs)
	}
	m.Menus, m.Plugins, m.PendingPages = buildPrototype(plugins, sortedPluginIDs(plugins))
	m.Pages = loadPagePrototypes(designDir)

	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return err
	}
	out := filepath.Join(outDir, "index.html")
	if err := os.WriteFile(out, []byte(renderDesignHTML(m)), 0o644); err != nil {
		return err
	}
	report.Info("已生成 %s（%d 场景 / %d 插件 / %d 表）——用浏览器打开即可", out, len(m.Scenarios), m.PluginCount, m.TableCount)
	return nil
}

// loadPlugins 扫描 app/plugins/*/plugin.json 与其 db/migration/*.sql（Flyway 化后的建表脚本）。
func loadPlugins(dir string) (map[string]dvPlugin, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	out := map[string]dvPlugin{}
	for _, e := range entries {
		if !e.IsDir() {
			continue
		}
		pj := filepath.Join(dir, e.Name(), "plugin.json")
		data, err := os.ReadFile(pj)
		if err != nil {
			continue
		}
		var raw struct {
			ID   string `json:"id"`
			Name string `json:"name"`
			Menus []struct {
				Title  string `json:"title"`
				Path   string `json:"path"`
				Parent string `json:"parent"`
				Order  int    `json:"order"`
			} `json:"menus"`
			API []struct {
				Method, Path, Handler, Permission string
			} `json:"api"`
			Frontend struct {
				Routes []struct {
					Key, Path, Title, Permission string
					Platform                     bool
				} `json:"routes"`
			} `json:"frontend"`
		}
		if err := json.Unmarshal(data, &raw); err != nil {
			continue
		}
		id := raw.ID
		if id == "" {
			id = e.Name()
		}
		p := dvPlugin{ID: id, Name: raw.Name, Menus: []dvMenu{}, Pages: []dvPage{}, APIs: []dvAPI{}, Tables: []dvTable{}}
		for _, mn := range raw.Menus {
			p.Menus = append(p.Menus, dvMenu{mn.Title, mn.Path, mn.Parent, mn.Order})
		}
		for _, a := range raw.API {
			p.APIs = append(p.APIs, dvAPI{a.Method, a.Path, a.Handler, a.Permission})
		}
		for _, r := range raw.Frontend.Routes {
			p.Pages = append(p.Pages, dvPage{r.Title, r.Path, r.Key, r.Platform})
		}
		// 插件建表脚本已 Flyway 化（41 册 §3.2-4）：读 db/migration 下的全部版本脚本
		scripts, _ := filepath.Glob(filepath.Join(dir, e.Name(), "db", "migration", "*.sql"))
		var sb strings.Builder
		for _, s := range scripts {
			if b, err := os.ReadFile(s); err == nil {
				sb.Write(b)
				sb.WriteString("\n")
			}
		}
		if sb.Len() > 0 {
			p.Tables = parseSchema(sb.String())
		}
		out[id] = p
	}
	return out, nil
}

func parseSchema(sql string) []dvTable {
	var tables []dvTable
	for _, m := range reCreateTable.FindAllStringSubmatch(sql, -1) {
		cols := reColumn.FindAllStringSubmatch(m[2], -1)
		var names []string
		for _, c := range cols {
			names = append(names, c[1])
		}
		tables = append(tables, dvTable{m[1], names})
	}
	return tables
}

// loadHostRoutes 抽取内核接口（去重、排序）。
func loadHostRoutes(javaDir string) []dvAPI {
	seen := map[string]bool{}
	out := []dvAPI{}
	_ = filepath.Walk(javaDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || !strings.HasSuffix(path, ".java") {
			return nil
		}
		data, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		for _, mm := range reHostRoute.FindAllStringSubmatch(string(data), -1) {
			key := mm[1] + " " + mm[2]
			if !seen[key] {
				seen[key] = true
				out = append(out, dvAPI{mm[1], mm[2], "", ""})
			}
		}
		return nil
	})
	sort.Slice(out, func(i, j int) bool { return out[i].Path < out[j].Path })
	return out
}

// loadDesignDocs 把 08_设计文档/ 下的**设计正文**（排除 00_索引 与 90_输入稿）逐篇读进来，
// 每篇作为一个导航项；篇内 `## ` 章节渲染为正文，与它引用到的插件数据合并。
//
// 为什么按「篇」而不是按「场景」：设计重构后，编排单位是文档（总体 / 菜单 / 数据模型…），
// 不再是「业务场景清册」。文件缺失或一篇都没读到 → **报错**（不静默给空）。
func loadDesignDocs(designDir string, plugins map[string]dvPlugin) ([]dvScenario, error) {
	entries, err := os.ReadDir(designDir)
	if err != nil {
		return nil, fmt.Errorf("读设计目录失败：%s", err)
	}
	var files []string
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") {
			continue // 90_输入稿/ 是目录，天然排除
		}
		if e.Name() == "00_索引.md" {
			continue // 索引即导航本身，不重复
		}
		files = append(files, e.Name())
	}
	if len(files) == 0 {
		return nil, fmt.Errorf("%s 下没有设计正文（*.md）——是否被移动/改名了？", designDir)
	}
	sort.Strings(files)

	var out []dvScenario
	for _, name := range files {
		data, err := os.ReadFile(filepath.Join(designDir, name))
		if err != nil {
			return nil, err
		}
		lines := strings.Split(string(data), "\n")

		type chunk struct {
			title string
			body  []string
		}
		var chunks []chunk
		for _, ln := range lines {
			if strings.HasPrefix(ln, "## ") {
				chunks = append(chunks, chunk{title: strings.TrimSpace(strings.TrimPrefix(ln, "## "))})
				continue
			}
			if len(chunks) > 0 {
				chunks[len(chunks)-1].body = append(chunks[len(chunks)-1].body, ln)
			}
		}
		sc := dvScenario{Title: strings.TrimSuffix(name, ".md"), HTML: miniMarkdown(string(data)),
			Plugins: []string{}, Menus: []dvMenu{}, Pages: []dvPage{}, APIs: []dvAPI{}, Tables: []dvTable{}}
		// 篇里 `backtick-的插件 id` → 该篇涉及的插件（进而带出菜单/页面/接口/表）
		for _, id := range matchPluginIDs(string(data), plugins) {
			sc.Plugins = append(sc.Plugins, id)
			p := plugins[id]
			sc.Menus = append(sc.Menus, p.Menus...)
			sc.Pages = append(sc.Pages, p.Pages...)
			sc.APIs = append(sc.APIs, p.APIs...)
			sc.Tables = append(sc.Tables, p.Tables...)
		}
		sort.Strings(sc.Plugins)
		out = append(out, sc)
	}
	return out, nil
}

// matchPluginIDs 抽出文本里所有 `backtick` 且确实是已知插件 id 的记号。
func matchPluginIDs(text string, plugins map[string]dvPlugin) []string {
	seen := map[string]bool{}
	var ids []string
	for _, mm := range reBacktickID.FindAllStringSubmatch(text, -1) {
		id := mm[1]
		if _, ok := plugins[id]; ok && !seen[id] {
			seen[id] = true
			ids = append(ids, id)
		}
	}
	return ids
}

// ---------------- 极简 Markdown → HTML（只覆盖本项目文档用到的语法） ----------------

var reInlineCode = regexp.MustCompile("`([^`]+)`")
var reBold = regexp.MustCompile(`\*\*([^*]+)\*\*`)

func inline(s string) string {
	s = html.EscapeString(s)
	s = reInlineCode.ReplaceAllString(s, "<code>$1</code>")
	s = reBold.ReplaceAllString(s, "<b>$1</b>")
	return s
}

func miniMarkdown(md string) string {
	lines := strings.Split(md, "\n")
	var b strings.Builder
	inList := false
	inTable := false
	closeList := func() {
		if inList {
			b.WriteString("</ul>\n")
			inList = false
		}
	}
	closeTable := func() {
		if inTable {
			b.WriteString("</tbody></table>\n")
			inTable = false
		}
	}
	for _, raw := range lines {
		ln := strings.TrimRight(raw, " \t")
		trimmed := strings.TrimSpace(ln)
		switch {
		case trimmed == "":
			closeList()
			closeTable()
		case strings.HasPrefix(trimmed, "#### "):
			closeList()
			closeTable()
			fmt.Fprintf(&b, "<h4>%s</h4>\n", inline(strings.TrimPrefix(trimmed, "#### ")))
		case strings.HasPrefix(trimmed, "### "):
			closeList()
			closeTable()
			fmt.Fprintf(&b, "<h3>%s</h3>\n", inline(strings.TrimPrefix(trimmed, "### ")))
		case strings.HasPrefix(trimmed, "## "):
			closeList()
			closeTable()
			fmt.Fprintf(&b, "<h2>%s</h2>\n", inline(strings.TrimPrefix(trimmed, "## ")))
		case strings.HasPrefix(trimmed, "> "):
			closeList()
			closeTable()
			fmt.Fprintf(&b, "<blockquote>%s</blockquote>\n", inline(strings.TrimPrefix(trimmed, "> ")))
		case strings.HasPrefix(trimmed, "|"):
			closeList()
			cells := splitCells(trimmed)
			if isSepRow(cells) {
				continue
			}
			if !inTable {
				b.WriteString("<table class='md'><tbody>\n")
				inTable = true
			}
			b.WriteString("<tr>")
			for _, c := range cells {
				fmt.Fprintf(&b, "<td>%s</td>", inline(c))
			}
			b.WriteString("</tr>\n")
		case strings.HasPrefix(trimmed, "- "):
			closeTable()
			if !inList {
				b.WriteString("<ul>\n")
				inList = true
			}
			fmt.Fprintf(&b, "<li>%s</li>\n", inline(strings.TrimPrefix(trimmed, "- ")))
		default:
			closeList()
			closeTable()
			fmt.Fprintf(&b, "<p>%s</p>\n", inline(trimmed))
		}
	}
	closeList()
	closeTable()
	return b.String()
}

func splitCells(row string) []string {
	row = strings.Trim(row, "|")
	parts := strings.Split(row, "|")
	for i := range parts {
		parts[i] = strings.TrimSpace(parts[i])
	}
	return parts
}

func isSepRow(cells []string) bool {
	for _, c := range cells {
		if strings.Trim(c, "-: ") != "" {
			return false
		}
	}
	return true
}

// ---------------- 渲染 HTML ----------------


// design_view.html 是整页模板（移出 Go 源码，既缩小文件、也便于直接编辑）。
//
//go:embed design_view.html
var designHTML string

func renderDesignHTML(m dvModel) string {
	blob, _ := json.Marshal(m)
	return strings.Replace(designHTML, "__DATA__", string(blob), 1)
}