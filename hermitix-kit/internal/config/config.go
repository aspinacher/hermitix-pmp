// Package config 解析 config/projects.yml——hermitix-kit 项目注册表的数据源。
//
// 依赖纪律(规范 §6):仅标准库 + spf13/cobra,不引入 yaml 库。因此这里实现
// 一个「够用且报错明确」的 YAML 子集解析器。受支持语法(出现新需求先改设计
// 再扩展,不静默吞错):
//   - 整行注释(# 开头)与 " #"(空格+#)行内注释;空行
//   - key: value(标量一律按字符串收,int 字段再转)
//   - key:(空值)后跟更深缩进的嵌套块(map 或列表)
//   - "- item" 标量列表;"- key: value" 列表项映射,续行键与首键对齐
//
// 明确不支持:Tab 缩进、流式写法 [a, b]、锚点/引用、多行标量、引号转义。
package config

import (
	"fmt"
	"sort"
	"strconv"
	"strings"
)

// DefaultThresholdMB 内存守护缺省阈值(MB):可用低于此值 hx build 拒绝执行。
const DefaultThresholdMB = 4096

// allowedBuilders 允许的构建器类型。新增构建器 = 加到这里 + cmdutil.defaultBuildCmd
// 加一条缺省命令映射,两处都改完才是一个完整的新构建器。
var allowedBuilders = map[string]bool{"maven": true, "cargo": true, "go": true}

// Module 一个可构建单元:构建器类型 + 工作目录 + 命令映射。
type Module struct {
	Name      string
	Builder   string   // maven | cargo | go
	Workdir   string   // 相对项目根;空 = 项目根
	BuildCmd  []string // 覆盖该构建器的缺省命令(首元素是可执行名,如 mvn/go/cargo)
	BuildArgs []string // 追加到最终命令之后的参数
}

// Project 一个被管理项目的定义。
type Project struct {
	Name    string
	Path    string // 相对 hermitix-kit 根
	Desc    string
	Modules []Module
	// RunTargets 可启动目标(run: 段,可选);Smoke 冒烟方案(smoke: 段,可选)。
	// 通用化:新项目的启动/冒烟只写配置,不改核心代码。
	RunTargets []RunTarget
	Smoke      *SmokeConfig
	// Params 项目级参数表(params: 段,可选):domain 命令的项目常量(如 mock 的
	// runModes/metricsPort)走配置;kit 核心只认「标量或字符串列表」的通用形状,
	// 具体键名由各域命令解释——配置化核心的又一块拼图。
	Params map[string]any
	// Actions 低频动作透传表(actions: 段,可选):hx mock <action> 的配置化
	// exec 直调——低频动作不强行重写,按本表直调项目内既有工具(如 mock 的 hutil)。
	Actions []ActionDef
}

// Root projects.yml 的根结构。
type Root struct {
	MemThresholdMB int
	Projects       []*Project
}

// Parse 解析 projects.yml 文本。任何语法/字段错误都带行号报出,不静默降级。
func Parse(src string) (*Root, error) {
	p, err := newParser(src)
	if err != nil {
		return nil, err
	}
	if len(p.lines) == 0 {
		return nil, fmt.Errorf("projects.yml 为空:至少要定义 projects")
	}
	if p.lines[0].indent != 0 {
		return nil, fmt.Errorf("第 %d 行:顶层键必须顶格(第 0 列)", p.lines[0].num)
	}
	v, err := p.parseMap(0)
	if err != nil {
		return nil, err
	}
	m, ok := v.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("顶层必须是键值映射")
	}
	root := &Root{MemThresholdMB: DefaultThresholdMB}
	for _, key := range sortedKeys(m) {
		switch key {
		case "memThresholdMB":
			n, err := toInt(m[key], "memThresholdMB")
			if err != nil {
				return nil, err
			}
			if n <= 0 {
				return nil, fmt.Errorf("memThresholdMB 必须是正整数,得到 %d", n)
			}
			root.MemThresholdMB = n
		case "projects":
			pm, ok := m[key].(map[string]any)
			if !ok {
				return nil, fmt.Errorf("projects: 必须是「项目名: 定义」的映射")
			}
			for _, name := range sortedKeys(pm) {
				proj, err := parseProject(name, pm[name])
				if err != nil {
					return nil, err
				}
				root.Projects = append(root.Projects, proj)
			}
		default:
			return nil, fmt.Errorf("未知顶层键 %q(允许:memThresholdMB, projects)", key)
		}
	}
	if len(root.Projects) == 0 {
		return nil, fmt.Errorf("projects: 至少要定义一个项目")
	}
	return root, nil
}

func parseProject(name string, raw any) (*Project, error) {
	pm, ok := raw.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("projects.%s: 必须是映射", name)
	}
	proj := &Project{Name: name}
	seenModule := map[string]bool{}
	for _, key := range sortedKeys(pm) {
		switch key {
		case "path":
			s, err := toStr(pm[key], "projects."+name+".path")
			if err != nil {
				return nil, err
			}
			proj.Path = s
		case "desc":
			s, err := toStr(pm[key], "projects."+name+".desc")
			if err != nil {
				return nil, err
			}
			proj.Desc = s
		case "modules":
			items, ok := pm[key].([]any)
			if !ok {
				return nil, fmt.Errorf("projects.%s.modules: 必须是列表(每项一个模块)", name)
			}
			for i, it := range items {
				mod, err := parseModule(name, i, it)
				if err != nil {
					return nil, err
				}
				if seenModule[mod.Name] {
					return nil, fmt.Errorf("projects.%s: 模块名重复:%s", name, mod.Name)
				}
				seenModule[mod.Name] = true
				proj.Modules = append(proj.Modules, *mod)
			}
		case "run":
			rts, perr := parseRunTargets("projects."+name+".run", pm[key])
			if perr != nil {
				return nil, perr
			}
			proj.RunTargets = rts
		case "smoke":
			sc, perr := parseSmoke("projects."+name+".smoke", pm[key])
			if perr != nil {
				return nil, perr
			}
			proj.Smoke = sc
		case "params":
			pp, perr := parseParams("projects."+name+".params", pm[key])
			if perr != nil {
				return nil, perr
			}
			proj.Params = pp
		case "actions":
			acts, perr := parseActions("projects."+name+".actions", pm[key])
			if perr != nil {
				return nil, perr
			}
			proj.Actions = acts
		default:
			return nil, fmt.Errorf("projects.%s: 未知键 %q(允许:path, desc, modules, run, smoke, params, actions)", name, key)
		}
	}
	if proj.Path == "" {
		return nil, fmt.Errorf("projects.%s: 缺少 path(相对 hermitix-kit 根的路径)", name)
	}
	return proj, nil
}

func parseModule(projName string, idx int, raw any) (*Module, error) {
	field := fmt.Sprintf("projects.%s.modules[%d]", projName, idx)
	pm, ok := raw.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是映射", field)
	}
	mod := &Module{}
	for _, key := range sortedKeys(pm) {
		var err error
		switch key {
		case "name":
			mod.Name, err = toStr(pm[key], field+".name")
		case "builder":
			mod.Builder, err = toStr(pm[key], field+".builder")
		case "workdir":
			mod.Workdir, err = toStr(pm[key], field+".workdir")
		case "buildCmd":
			mod.BuildCmd, err = toStrList(pm[key], field+".buildCmd")
		case "buildArgs":
			mod.BuildArgs, err = toStrList(pm[key], field+".buildArgs")
		default:
			return nil, fmt.Errorf("%s: 未知键 %q(允许:name, builder, workdir, buildCmd, buildArgs)", field, key)
		}
		if err != nil {
			return nil, err
		}
	}
	if mod.Name == "" {
		return nil, fmt.Errorf("%s: 缺少 name", field)
	}
	if mod.Builder == "" {
		return nil, fmt.Errorf("%s: 缺少 builder(允许:%s)", field, builderNames())
	}
	if !allowedBuilders[mod.Builder] {
		return nil, fmt.Errorf("%s.builder=%q 不在允许范围(%s)", field, mod.Builder, builderNames())
	}
	return mod, nil
}

func builderNames() string {
	names := make([]string, 0, len(allowedBuilders))
	for k := range allowedBuilders {
		names = append(names, k)
	}
	sort.Strings(names)
	return strings.Join(names, "/")
}

// ---- YAML 子集行解析 ----

type rawLine struct {
	indent int
	text   string // 去掉缩进与注释后的内容
	num    int    // 1 起始行号,报错定位用
}

type parser struct {
	lines []rawLine
	pos   int
}

func newParser(src string) (*parser, error) {
	p := &parser{}
	for i, raw := range strings.Split(src, "\n") {
		raw = strings.TrimRight(raw, "\r")
		indent := 0
		for indent < len(raw) && raw[indent] == ' ' {
			indent++
		}
		if indent < len(raw) && raw[indent] == '\t' {
			return nil, fmt.Errorf("第 %d 行:不允许 Tab 缩进(子集只认空格)", i+1)
		}
		text := strings.TrimRight(raw[indent:], " ")
		if text == "" || strings.HasPrefix(text, "#") {
			continue
		}
		// 行内注释:仅当 " #"(前面有空格)才截断,避免误伤值里紧贴的 #
		if idx := strings.Index(text, " #"); idx >= 0 {
			text = strings.TrimRight(text[:idx], " ")
		}
		if text == "" {
			continue
		}
		p.lines = append(p.lines, rawLine{indent: indent, text: text, num: i + 1})
	}
	return p, nil
}

// parseBlock 解析自当前行起的一个块:列表("- " 开头)或映射。
func (p *parser) parseBlock(indent int) (any, error) {
	if p.pos >= len(p.lines) {
		return nil, fmt.Errorf("块为空:缺少缩进内容")
	}
	ln := p.lines[p.pos]
	if isListItem(ln.text) {
		return p.parseList(ln.indent)
	}
	return p.parseMap(ln.indent)
}

func (p *parser) parseMap(indent int) (any, error) {
	m := map[string]any{}
	for p.pos < len(p.lines) {
		ln := p.lines[p.pos]
		if ln.indent < indent {
			break
		}
		if ln.indent > indent {
			return nil, fmt.Errorf("第 %d 行:意外的深层缩进(期望第 %d 列)", ln.num, indent)
		}
		if isListItem(ln.text) {
			return nil, fmt.Errorf("第 %d 行:映射中混入列表项 %q", ln.num, ln.text)
		}
		key, val, hasColon := splitKeyValue(ln.text)
		if !hasColon {
			return nil, fmt.Errorf("第 %d 行:映射键缺少冒号:%q", ln.num, ln.text)
		}
		p.pos++
		if val != "" {
			if _, dup := m[key]; dup {
				return nil, fmt.Errorf("第 %d 行:重复键 %q", ln.num, key)
			}
			m[key] = val
			continue
		}
		// "key:" → 嵌套块(下一行更深)或空值
		if p.pos < len(p.lines) && p.lines[p.pos].indent > indent {
			v, err := p.parseBlock(p.lines[p.pos].indent)
			if err != nil {
				return nil, err
			}
			if _, dup := m[key]; dup {
				return nil, fmt.Errorf("第 %d 行:重复键 %q", ln.num, key)
			}
			m[key] = v
		} else {
			if _, dup := m[key]; dup {
				return nil, fmt.Errorf("第 %d 行:重复键 %q", ln.num, key)
			}
			m[key] = ""
		}
	}
	return m, nil
}

func (p *parser) parseList(indent int) (any, error) {
	var out []any
	for p.pos < len(p.lines) {
		ln := p.lines[p.pos]
		if ln.indent != indent || !isListItem(ln.text) {
			break
		}
		rest := strings.TrimSpace(ln.text[1:]) // 去掉 '-'
		if rest == "" {
			return nil, fmt.Errorf("第 %d 行:不支持空列表项", ln.num)
		}
		if _, _, hasColon := splitKeyValue(rest); hasColon {
			// "- key: value" 列表项映射:把首行原位改写成 key 行(首键列 =
			// '-' 后首个非空格列),交给 parseMap 统一处理续行与嵌套。
			col := indent + 1 + leadingSpaces(ln.text[1:])
			p.lines[p.pos] = rawLine{indent: col, text: rest, num: ln.num}
			v, err := p.parseMap(col)
			if err != nil {
				return nil, err
			}
			out = append(out, v)
		} else {
			out = append(out, rest)
			p.pos++
		}
	}
	return out, nil
}

func isListItem(text string) bool {
	return text == "-" || strings.HasPrefix(text, "- ")
}

// splitKeyValue 按第一个冒号切 key 与 value;无冒号时 hasColon=false。
// 值内部的冒号(如 D:\path)原样保留。
func splitKeyValue(text string) (key, val string, hasColon bool) {
	idx := strings.IndexByte(text, ':')
	if idx < 0 {
		return "", "", false
	}
	return strings.TrimSpace(text[:idx]), strings.TrimSpace(text[idx+1:]), true
}

func leadingSpaces(s string) int {
	n := 0
	for n < len(s) && s[n] == ' ' {
		n++
	}
	return n
}

func sortedKeys(m map[string]any) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

func toStr(v any, field string) (string, error) {
	s, ok := v.(string)
	if !ok {
		return "", fmt.Errorf("%s: 需要字符串标量", field)
	}
	return s, nil
}

// toBool 解析布尔标量;只接受 true/false,其余报错(配置错误要显式,不静默当 false)。
func toBool(v any, field string) (bool, error) {
	s, ok := v.(string)
	if !ok {
		return false, fmt.Errorf("%s: 需要布尔标量(true/false)", field)
	}
	switch s {
	case "true":
		return true, nil
	case "false":
		return false, nil
	default:
		return false, fmt.Errorf("%s: %q 不是 true/false", field, s)
	}
}

func toInt(v any, field string) (int, error) {
	s, ok := v.(string)
	if !ok {
		return 0, fmt.Errorf("%s: 需要整数标量", field)
	}
	n, err := strconv.Atoi(s)
	if err != nil {
		return 0, fmt.Errorf("%s: %q 不是整数", field, s)
	}
	return n, nil
}

func toStrList(v any, field string) ([]string, error) {
	items, ok := v.([]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是列表(- 每行一项)", field)
	}
	out := make([]string, 0, len(items))
	for i, it := range items {
		s, ok := it.(string)
		if !ok {
			return nil, fmt.Errorf("%s[%d]: 需要字符串标量", field, i)
		}
		out = append(out, s)
	}
	return out, nil
}
