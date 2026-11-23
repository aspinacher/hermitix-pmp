// Package config 提供 hermitix-orbit 辅助工具的通用配置读取。
//
// 设计原则（对齐 docs/05_开发指南/06_工具链配置.md 与行业最佳实践）：
//   - 分层来源 + 固定优先级：默认值 < defaults.yaml < local.yaml < 环境变量 < 命令行标志
//   - 单一 Schema：一份带 tag 的结构体即唯一事实源，派生默认值、校验、导出
//   - Profile：dev / container / ci，收编「本机 vs 容器」两种地址为数据而非代码
//   - 敏感项（secret）只走环境变量，show / export 一律脱敏
//
// 只用标准库（内置极简 YAML 解析器，仅支持本工具需要的两级 key: value）。
package config

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// Config 是单一 Schema：所有配置键的类型、默认值、环境变量名集中在此。
type Config struct {
	App      AppConfig      // 被辅助系统地址
	Build    BuildConfig    // JDK / Maven 工具链
	Smoke    SmokeConfig    // 冒烟参数
	Deploy   DeployConfig   // 部署参数（容器专用，与 smoke 分开）
	Agent    AgentConfig    // 执行机账号
	Coverage CoverageConfig // 覆盖率门禁
	LLM      LLMConfig      // 大模型用量
	Project  ProjectConfig  // 项目专有项（换项目只改配置，不改源码）
	// Compliance 规范自查的判定口径（换项目时可改）
	Compliance ComplianceConfig

	Profile    string // 运行环境：dev / container / ci
	configPath string // 实际加载的配置文件路径（where 子命令用）
	sources    map[string]string
}

type AppConfig struct {
	BaseURL string // 被辅助系统地址
	Port    int    // 冒烟用的应用端口
	JarPath string // 打包产物路径（相对仓库根）
}

type BuildConfig struct {
	JavaHome  string // JDK 根目录
	MavenHome string // Maven 根目录
}

type SmokeConfig struct {
	DefaultPort int // 冒烟默认端口
	WaitSec     int // 等待服务就绪的最长秒数
	// MockHost 冒烟自带 mock 服务**播报给平台**的主机名（空 = 自动推断：
	// --base 是本机 → 127.0.0.1；看着是容器 → host.docker.internal）。
	// 非 Docker Desktop 的运行时用这个键覆盖。
	MockHost string
}

type DeployConfig struct {
	// WaitSec 等待容器内应用就绪的最长秒数。**与 SmokeConfig.WaitSec 分开**：
	// 容器里 20+ 插件要逐个建表 + 注册路由，实测约 2.5 分钟；smoke 的 90s 是
	// 本地起 jar 的口径，直接套用会误报「未就绪」。
	WaitSec int
}

type AgentConfig struct {
	User     string // 执行机服务账号
	Password string // 口令（secret：只认环境变量）
}

type CoverageConfig struct {
	MinLineCoverage float64 // 行覆盖率门禁基线（%）
}

type LLMConfig struct {
	UsageLog string // 用量日志路径
}

// ProjectConfig 是**换项目要改的那一小把值**。设计目标：本工具用于另一个项目时，
// 只改 tools/config/local.yaml 或命令行标志，源码零改。
//
// 因此这里的默认值一律取「项目中性」：拿不准就留空，让调用方决定是降级还是报错。
type ProjectConfig struct {
	// Name 项目名（仅展示，以及 Artifact 缺省时的产物名前缀）
	Name string
	// PluginDirs 插件源码目录（相对仓库根）。空数组 = 本项目**没有插件机制**——
	// 依赖插件的能力（llm-context 的插件清单、permaudit 的插件权限审计）据此降级。
	PluginDirs []string
	// Artifact 打包产物名（相对仓库根）。空 = 由 app.jarPath 决定。
	Artifact string
}

// ComplianceConfig 是「规范自查」的判定口径。
//
// 这些项在 hermitix-orbit 里对应具体的文档 / 目录约定；换到别的项目，约定不同，
// 所以做成**可声明的检查项**而不是写死的路径。默认值与 hermitix-orbit 现行一致。
type ComplianceConfig struct {
	// DecisionsDir 评审纪要所在目录（相对仓库根）
	DecisionsDir string
	// RoadmapGlob 规划文档的 glob（相对仓库根）
	RoadmapGlob string
	// PythonEntry 是否要求「Python 工具统一入口 scripts/run_tool.py」存在。
	// hermitix-orbit 早期是双实现（Go + Python），故默认 true；Python 移除后置 false。
	PythonEntry bool
	// CollabDoc 跨分支协作机制文档（相对仓库根）。多分支仓库（功能推进 + 多语言重写）
	// 才有意义；单分支项目置空即跳过该项检查。
	CollabDoc string
	// UpstreamIssueList 上游资产问题清单（相对仓库根）——重构分支复用共享层时
	// 记录上游缺陷的载体。置空跳过。
	UpstreamIssueList string
}

// Sections 返回全部合法 section 名。
//
// 单一事实源：命令行要判断「某个 --x.y 是不是配置键」，问这里，不再各处手抄一份
// （曾因手抄清单漏更新，新增 project / compliance 段的标志全被当成位置参数）。
func Sections() []string {
	return []string{"app", "build", "smoke", "deploy", "agent", "coverage", "llm", "project", "compliance", "profile"}
}

// IsSection 判断是否为已知 section。
func IsSection(name string) bool {
	for _, s := range Sections() {
		if s == name {
			return true
		}
	}
	return false
}

// Option 是加载时的可选覆盖（命令行标志）。
type Option func(*Config)

// WithProfile 指定运行环境。
func WithProfile(p string) Option {
	return func(c *Config) { c.Profile = strings.ToLower(strings.TrimSpace(p)) }
}

// WithConfigPath 显式指定配置文件路径。
func WithConfigPath(p string) Option {
	return func(c *Config) { c.configPath = p }
}

// WithFlag 设置单个键值，形如 app.baseUrl=http://app:8080。
func WithFlag(kv string) Option {
	return func(c *Config) { _ = setDotted(c, kv) }
}

// Load 按优先级加载配置：默认值 < defaults.yaml < local.yaml < 环境变量 < 命令行标志，
// 最后应用 profile 修正。
func Load(opts ...Option) (*Config, error) {
	cfg := defaults()
	cfg.sources = map[string]string{}

	if err := cfg.loadYaml(filepath.Join("tools", "config", "defaults.yaml"), "defaults.yaml"); err != nil {
		return nil, err
	}
	if err := cfg.loadYaml(filepath.Join("tools", "config", "local.yaml"), "local.yaml"); err != nil {
		return nil, err
	}
	cfg.loadEnv()
	for _, opt := range opts {
		opt(cfg)
	}
	cfg.applyProfile()
	return cfg, nil
}

// LoadForProbe 加载配置并把给定覆盖应用其上，用于「某个键被命令行覆盖成了多少」的探测。
// 与 Load 的差别：不做 profile 修正之外的额外处理，纯粹为了读回覆盖值。
func LoadForProbe(opts ...Option) *Config {
	cfg := defaults()
	cfg.sources = map[string]string{}
	for _, opt := range opts {
		opt(cfg)
	}
	return cfg
}

// defaults 返回全部默认值（单一 Schema 的缺省形态）。
func defaults() *Config {
	return &Config{
		App: AppConfig{
			BaseURL: "http://localhost:8080",
			Port:    18080,
			JarPath: "target/hermitix-orbit.jar",
		},
		Build: BuildConfig{
			// 本机绝对路径**不进默认值**（本文件入库、团队共享）：留空让 build/package
			// 明确报错并提示去哪配，而不是拿一份只在本机成立的路径去 exec。
			// 本机值写 tools/config/local.yaml（gitignore）或环境变量 HERMITIX_BUILD_JAVAHOME。
			JavaHome:  "",
			MavenHome: "",
		},
		Smoke:  SmokeConfig{DefaultPort: 18082, WaitSec: 90},
		Deploy: DeployConfig{WaitSec: 180},
		Agent:  AgentConfig{User: "perf-agent"},
		// 项目专有项：默认全部留空 / 空列表 = 不假定任何项目结构。
		// 真实值由 tools/config/local.yaml 或 --project.xxx 给出（见 ProjectConfig 注释）。
		Project: ProjectConfig{},
		Compliance: ComplianceConfig{
			DecisionsDir:      "docs/09_决策记录",
			RoadmapGlob:       "docs/*规划*.md,docs/*/*规划*.md",
			PythonEntry:       true,
			CollabDoc:         "docs/07_协作规范/04_跨分支协作.md",
			UpstreamIssueList: "docs/13_历史归档/24_施工执行方案与实录/02_重构分支.md",
		},
		// 行覆盖率门禁基线（%）。**一处定义在 `tools/config/defaults.yaml`**（入库、团队可见、
		// 可被 local.yaml / 环境变量 / 命令行逐级覆盖）；这里的值只在**那份 YAML 不存在**时兜底
		// （loadYaml 对缺失文件是容忍的）。改门禁请改 YAML——改完跑
		// `go test ./pkg/config -run CoverageGateStaysInSync`，它钉住两边不许分叉。
		Coverage: CoverageConfig{MinLineCoverage: 85},
		LLM:      LLMConfig{UsageLog: "logs/llm_usage.csv"},
		sources:  map[string]string{},
	}
}

// loadYaml 载入一个两级 YAML 文件（不存在则静默跳过）。
func (c *Config) loadYaml(path, layer string) error {
	data, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return fmt.Errorf("读取 %s 失败: %w", path, err)
	}
	for section, items := range parseYAML(string(data)) {
		for key, value := range items {
			dotted := section + "." + key
			if err := setDotted(c, dotted+"="+value); err != nil {
				return fmt.Errorf("解析 %s 的 %s 失败: %w", path, dotted, err)
			}
			c.sources[dotted] = layer
		}
	}
	if c.configPath == "" {
		c.configPath = path
	}
	return nil
}

// loadEnv 应用 HERMITIX_* 环境变量。
//
// 只按「有没有设置」判断（os.LookupEnv 的 ok），**不按值是否为空**：
// 显式设成空串就是显式要求清空（如 HERMITIX_PROJECT_PLUGIN_DIRS= 表示无插件机制）。
// 若要求非空，则「想清空一项」永远做不到。
func (c *Config) loadEnv() {
	for _, e := range envBindings() {
		if raw, ok := os.LookupEnv(e.env); ok {
			_ = setDotted(c, e.key+"="+raw)
			c.sources[e.key] = "env:" + e.env
		}
	}
}

type envBinding struct{ key, env string }

func envBindings() []envBinding {
	return []envBinding{
		{"app.baseUrl", "HERMITIX_APP_BASE_URL"},
		{"app.port", "HERMITIX_APP_PORT"},
		{"app.jarPath", "HERMITIX_JAR_PATH"},
		{"build.javaHome", "HERMITIX_JAVA_HOME"},
		{"build.mavenHome", "HERMITIX_MAVEN_HOME"},
		{"smoke.defaultPort", "HERMITIX_SMOKE_PORT"},
		{"smoke.waitSec", "HERMITIX_SMOKE_WAIT"},
		{"deploy.waitSec", "HERMITIX_DEPLOY_WAIT"},
		{"agent.user", "HERMITIX_AGENT_USER"},
		{"agent.password", "HERMITIX_AGENT_PASSWORD"},
		{"coverage.minLineCoverage", "HERMITIX_COVERAGE_MIN"},
		{"llm.usageLog", "HERMITIX_LLM_USAGE_LOG"},
		{"project.pluginDirs", "HERMITIX_PROJECT_PLUGIN_DIRS"},
		{"compliance.pythonEntry", "HERMITIX_COMPLIANCE_PYTHON_ENTRY"},
		{"profile", "HERMITIX_PROFILE"},
	}
}

// applyProfile 按 profile 修正：container profile 把本机地址换成容器内服务名。
func (c *Config) applyProfile() {
	if c.Profile == "container" && c.sources["app.baseUrl"] != "env:HERMITIX_APP_BASE_URL" {
		from := c.sources["app.baseUrl"]
		if from == "" || from == "defaults.yaml" || from == "local.yaml" {
			c.App.BaseURL = "http://app:8080"
			c.sources["app.baseUrl"] = "profile:container"
		}
	}
}

// setDotted 按 "section.key=value" 写入（YAML / 环境变量 / 命令行共用一条路径）。
func setDotted(c *Config, kv string) error {
	eq := strings.Index(kv, "=")
	if eq < 0 {
		return fmt.Errorf("无效的键值对：%s（期望 section.key=value）", kv)
	}
	key, value := strings.TrimSpace(kv[:eq]), kv[eq+1:]
	section, field, ok := strings.Cut(key, ".")
	if !ok {
		return fmt.Errorf("无效的键：%s（期望 section.key）", key)
	}
	value = unquote(value)

	switch section {
	case "app":
		switch field {
		case "baseUrl":
			c.App.BaseURL = value
		case "port":
			c.App.Port = atoi(value)
		case "jarPath":
			c.App.JarPath = value
		}
	case "build":
		switch field {
		case "javaHome":
			c.Build.JavaHome = value
		case "mavenHome":
			c.Build.MavenHome = value
		}
	case "smoke":
		switch field {
		case "defaultPort":
			c.Smoke.DefaultPort = atoi(value)
		case "waitSec":
			c.Smoke.WaitSec = atoi(value)
		case "deployWaitSec":
			c.Deploy.WaitSec = atoi(value)
		case "mockHost":
			c.Smoke.MockHost = value
		}
	case "agent":
		switch field {
		case "user":
			c.Agent.User = value
		case "password":
			c.Agent.Password = value
		}
	case "coverage":
		if field == "minLineCoverage" {
			c.Coverage.MinLineCoverage = atof(value)
		}
	case "llm":
		if field == "usageLog" {
			c.LLM.UsageLog = value
		}
	case "project":
		switch field {
		case "name":
			c.Project.Name = value
		case "artifact":
			c.Project.Artifact = value
		case "pluginDirs":
			// 逗号分隔（YAML 解析器只认两级 key: value，不支持列表）
			c.Project.PluginDirs = splitList(value)
		}
	case "compliance":
		switch field {
		case "decisionsDir":
			c.Compliance.DecisionsDir = value
		case "roadmapGlob":
			c.Compliance.RoadmapGlob = value
		case "pythonEntry":
			// 布尔：只有显式的 true/1 才算开，其余（含空串）都算关
			c.Compliance.PythonEntry = value == "true" || value == "1"
		case "collabDoc":
			c.Compliance.CollabDoc = value
		case "upstreamIssueList":
			c.Compliance.UpstreamIssueList = value
		}
	case "profile":
		c.Profile = strings.ToLower(value)
	}
	return nil
}

// Get 按 section.key 取值；secret 项返回脱敏值。
func (c *Config) Get(section, key string) (string, bool) {
	switch section {
	case "app":
		switch key {
		case "baseUrl":
			return c.App.BaseURL, true
		case "port":
			return itoa(c.App.Port), true
		case "jarPath":
			return c.App.JarPath, true
		}
	case "build":
		switch key {
		case "javaHome":
			return c.Build.JavaHome, true
		case "mavenHome":
			return c.Build.MavenHome, true
		}
	case "smoke":
		switch key {
		case "defaultPort":
			return itoa(c.Smoke.DefaultPort), true
		case "waitSec":
			return itoa(c.Smoke.WaitSec), true
		case "deployWaitSec":
			return itoa(c.Deploy.WaitSec), true
		case "mockHost":
			return c.Smoke.MockHost, true
		}
	case "agent":
		switch key {
		case "user":
			return c.Agent.User, true
		case "password":
			return mask(c.Agent.Password), true
		}
	case "coverage":
		if key == "minLineCoverage" {
			return ftoa(c.Coverage.MinLineCoverage), true
		}
	case "llm":
		if key == "usageLog" {
			return c.LLM.UsageLog, true
		}
	case "project":
		switch key {
		case "name":
			return c.Project.Name, true
		case "artifact":
			return c.Project.Artifact, true
		case "pluginDirs":
			return strings.Join(c.Project.PluginDirs, ","), true
		}
	case "compliance":
		switch key {
		case "decisionsDir":
			return c.Compliance.DecisionsDir, true
		case "roadmapGlob":
			return c.Compliance.RoadmapGlob, true
		case "pythonEntry":
			return boolStr(c.Compliance.PythonEntry), true
		case "collabDoc":
			return c.Compliance.CollabDoc, true
		case "upstreamIssueList":
			return c.Compliance.UpstreamIssueList, true
		}
	}
	return "", false
}

// Show 打印生效值（敏感项脱敏）。
func (c *Config) Show() string {
	var b strings.Builder
	profile := c.Profile
	if profile == "" {
		profile = "dev"
	}
	fmt.Fprintf(&b, "hermitix-orbit-tool 生效配置（profile=%s）\n\n", profile)
	rows := []struct{ section, key, value string }{
		{"app", "baseUrl", c.App.BaseURL},
		{"app", "port", itoa(c.App.Port)},
		{"app", "jarPath", c.App.JarPath},
		{"build", "javaHome", c.Build.JavaHome},
		{"build", "mavenHome", c.Build.MavenHome},
		{"smoke", "defaultPort", itoa(c.Smoke.DefaultPort)},
		{"smoke", "waitSec", itoa(c.Smoke.WaitSec)},
		{"deploy", "waitSec", itoa(c.Deploy.WaitSec)},
		{"agent", "user", c.Agent.User},
		{"agent", "password", mask(c.Agent.Password)},
		{"coverage", "minLineCoverage", ftoa(c.Coverage.MinLineCoverage)},
		{"llm", "usageLog", c.LLM.UsageLog},
		{"project", "name", or(c.Project.Name, "（未设置）")},
		{"project", "pluginDirs", or(strings.Join(c.Project.PluginDirs, ", "), "（空 = 无插件机制）")},
		{"project", "artifact", or(c.Project.Artifact, "（未设置，用 app.jarPath）")},
		{"compliance", "pythonEntry", boolStr(c.Compliance.PythonEntry)},
	}
	for _, r := range rows {
		fmt.Fprintf(&b, "  %-24s = %s\n", r.section+"."+r.key, r.value)
	}
	return b.String()
}

// Where 说明每个键最终来自哪一层（可解释性：排查「为什么是这个值」）。
func (c *Config) Where() string {
	var b strings.Builder
	b.WriteString("配置键来源（优先级：默认值 < defaults.yaml < local.yaml < 环境变量 < 命令行 < profile 修正）\n\n")
	keys := []string{
		"app.baseUrl", "app.port", "app.jarPath",
		"build.javaHome", "build.mavenHome",
		"smoke.defaultPort", "smoke.waitSec",
		"deploy.waitSec",
		"agent.user", "agent.password",
		"coverage.minLineCoverage", "llm.usageLog",
		"project.pluginDirs",
		"compliance.pythonEntry",
	}
	width := 0
	for _, k := range keys {
		if len(k) > width {
			width = len(k)
		}
	}
	for _, k := range keys {
		layer := c.sources[k]
		if layer == "" {
			layer = "默认值"
		}
		fmt.Fprintf(&b, "  %-*s  <-  %s\n", width, k, layer)
	}
	fmt.Fprintf(&b, "\n  实际加载的配置文件：%s\n", or(c.configPath, "（无，仅用默认值与环境变量）"))
	return b.String()
}

// Export 按格式导出（env / json / shell），供子进程与其它语言消费。
// secret 项一律不导出。
func (c *Config) Export(format string) (string, error) {
	type plain struct {
		App struct {
			BaseURL string `json:"baseUrl"`
			Port    int    `json:"port"`
			JarPath string `json:"jarPath"`
		} `json:"app"`
		Build struct {
			JavaHome  string `json:"javaHome"`
			MavenHome string `json:"mavenHome"`
		} `json:"build"`
		Smoke struct {
			DefaultPort int `json:"defaultPort"`
			WaitSec     int `json:"waitSec"`
			DeployWait  int `json:"deployWaitSec"`
		} `json:"smoke"`
		Agent struct {
			User string `json:"user"`
		} `json:"agent"`
		Coverage struct {
			MinLineCoverage float64 `json:"minLineCoverage"`
		} `json:"coverage"`
		LLM struct {
			UsageLog string `json:"usageLog"`
		} `json:"llm"`
		Project struct {
			Name       string   `json:"name"`
			PluginDirs []string `json:"pluginDirs"`
			Artifact   string   `json:"artifact"`
		} `json:"project"`
		Profile string `json:"profile"`
	}
	p := plain{}
	p.App.BaseURL, p.App.Port, p.App.JarPath = c.App.BaseURL, c.App.Port, c.App.JarPath
	p.Build.JavaHome, p.Build.MavenHome = c.Build.JavaHome, c.Build.MavenHome
	p.Smoke.DefaultPort, p.Smoke.WaitSec = c.Smoke.DefaultPort, c.Smoke.WaitSec
	p.Agent.User = c.Agent.User
	p.Coverage.MinLineCoverage = c.Coverage.MinLineCoverage
	p.LLM.UsageLog = c.LLM.UsageLog
	p.Project.Name, p.Project.PluginDirs, p.Project.Artifact =
		c.Project.Name, c.Project.PluginDirs, c.Project.Artifact
	p.Profile = c.Profile
	if p.Profile == "" {
		p.Profile = "dev"
	}

	switch format {
	case "json":
		out, err := json.MarshalIndent(p, "", "  ")
		if err != nil {
			return "", err
		}
		return string(out) + "\n", nil
	case "env", "shell":
		pairs := [][2]string{
			{"HERMITIX_APP_BASE_URL", c.App.BaseURL},
			{"HERMITIX_APP_PORT", itoa(c.App.Port)},
			{"HERMITIX_JAR_PATH", c.App.JarPath},
			{"HERMITIX_JAVA_HOME", c.Build.JavaHome},
			{"HERMITIX_MAVEN_HOME", c.Build.MavenHome},
			{"HERMITIX_SMOKE_PORT", itoa(c.Smoke.DefaultPort)},
			{"HERMITIX_SMOKE_WAIT", itoa(c.Smoke.WaitSec)},
			{"HERMITIX_AGENT_USER", c.Agent.User},
			{"HERMITIX_COVERAGE_MIN", ftoa(c.Coverage.MinLineCoverage)},
			{"HERMITIX_LLM_USAGE_LOG", c.LLM.UsageLog},
			{"HERMITIX_PROJECT_PLUGIN_DIRS", strings.Join(c.Project.PluginDirs, ",")},
			{"HERMITIX_PROFILE", p.Profile},
		}
		var b strings.Builder
		for _, kv := range pairs {
			if kv[1] == "" {
				continue
			}
			if format == "shell" {
				fmt.Fprintf(&b, "export %s='%s'\n", kv[0], kv[1])
			} else {
				fmt.Fprintf(&b, "%s=%s\n", kv[0], kv[1])
			}
		}
		return b.String(), nil
	default:
		return "", fmt.Errorf("不支持的导出格式：%s（可用：env / json / shell）", format)
	}
}

// Validate 校验类型与取值范围；敏感项若非空则提示确认来源。
func (c *Config) Validate() error {
	var problems []string
	checkPort := func(name string, port int) {
		if port < 1 || port > 65535 {
			problems = append(problems, fmt.Sprintf("%s 必须是 1-65535，当前 %d", name, port))
		}
	}
	checkPort("app.port", c.App.Port)
	checkPort("smoke.defaultPort", c.Smoke.DefaultPort)
	if c.Smoke.WaitSec < 0 {
		problems = append(problems, fmt.Sprintf("smoke.waitSec 不能为负，当前 %d", c.Smoke.WaitSec))
	}
	if c.Coverage.MinLineCoverage < 0 || c.Coverage.MinLineCoverage > 100 {
		problems = append(problems, fmt.Sprintf("coverage.minLineCoverage 必须是 0-100，当前 %s", ftoa(c.Coverage.MinLineCoverage)))
	}
	if c.App.JarPath == "" {
		problems = append(problems, "app.jarPath 不能为空")
	}
	if c.Agent.Password != "" && !strings.HasPrefix(c.sources["agent.password"], "env:") {
		problems = append(problems, "agent.password 是敏感项，只能来自环境变量 HERMITIX_AGENT_PASSWORD（当前来自 "+or(c.sources["agent.password"], "配置")+"）")
	}
	if len(problems) > 0 {
		return fmt.Errorf("配置校验未通过：\n  - " + strings.Join(problems, "\n  - "))
	}
	return nil
}

// SchemaJSON 导出 JSON Schema（由单一 Schema 手工同步，供编辑器与大模型校验）。
func SchemaJSON() string {
	return `{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "title": "hermitix-orbit-tool config",
  "type": "object",
  "properties": {
    "app": {
      "type": "object",
      "properties": {
        "baseUrl":  { "type": "string", "default": "http://localhost:8080" },
        "port":     { "type": "integer", "minimum": 1, "maximum": 65535, "default": 18080 },
        "jarPath":  { "type": "string", "default": "target/hermitix-orbit.jar" }
      }
    },
    "build": {
      "type": "object",
      "properties": {
        "javaHome":  { "type": "string", "description": "JDK 根目录（本机值，不入库；留空则 build/package 报错并提示）" },
        "mavenHome": { "type": "string", "description": "Maven 根目录（同上）" }
      }
    },
    "project": {
      "type": "object",
      "description": "项目专有项：换项目主要改这一段",
      "properties": {
        "name":       { "type": "string" },
        "pluginDirs": { "type": "string", "description": "插件源码目录，逗号分隔；留空 = 无插件机制" },
        "artifact":   { "type": "string" }
      }
    },
    "smoke": {
      "type": "object",
      "properties": {
        "defaultPort": { "type": "integer", "minimum": 1, "maximum": 65535, "default": 18082 },
        "waitSec":     { "type": "integer", "minimum": 0, "default": 90 }
      }
    },
    "agent": {
      "type": "object",
      "properties": {
        "user":     { "type": "string", "default": "perf-agent" },
        "password": { "type": "string", "writeOnly": true }
      }
    },
    "coverage": {
      "type": "object",
      "properties": {
        "minLineCoverage": { "type": "number", "minimum": 0, "maximum": 100, "default": 85 }
      }
    },
    "compliance": {
      "type": "object",
      "description": "规范自查的判定口径；换项目时按自己的文档约定改",
      "properties": {
        "decisionsDir":       { "type": "string", "default": "docs/09_决策记录" },
        "roadmapGlob":        { "type": "string", "default": "docs/*规划*.md,docs/*/*规划*.md", "description": "规划文档的 glob（相对仓库根，**逗号分隔多个**——filepath.Glob 不支持 **）" },
        "pythonEntry":        { "type": "boolean", "default": true, "description": "是否要求 Python 工具入口存在；移除 Python 后置 false" },
        "collabDoc":          { "type": "string", "default": "docs/07_协作规范/04_跨分支协作.md", "description": "跨分支协作机制文档；单分支项目置空跳过" },
        "upstreamIssueList":  { "type": "string", "default": "docs/13_历史归档/24_施工执行方案与实录/02_重构分支.md", "description": "上游资产问题清单；换项目置空跳过" },
      }
    },
    "llm": {
      "type": "object",
      "properties": {
        "usageLog": { "type": "string", "default": "logs/llm_usage.csv" }
      }
    }
  }
}
`
}

// ---------- 极简 YAML 解析（两级 section.key: value，不引外部依赖） ----------

// parseYAML 只处理本工具用到的两级结构：
//
//	section:
//	  key: value
//
// 注释、空行、缩进不严格的情况都容错；列表 / 多行文本等复杂结构不支持也不需要。
func parseYAML(text string) map[string]map[string]string {
	result := map[string]map[string]string{}
	section := ""
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimRight(raw, "\r")
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "#") {
			continue
		}
		if strings.HasPrefix(trimmed, "-") {
			continue // 本工具配置不使用列表
		}
		colon := strings.Index(trimmed, ":")
		if colon < 0 {
			continue
		}
		key := strings.TrimSpace(trimmed[:colon])
		value := strings.TrimSpace(trimmed[colon+1:])
		if value == "" && !strings.HasPrefix(line, " ") && !strings.HasPrefix(line, "\t") {
			section = key // 无缩进且值为空 → 新 section
			if _, ok := result[section]; !ok {
				result[section] = map[string]string{}
			}
			continue
		}
		if section == "" {
			continue
		}
		result[section][key] = unquote(value)
	}
	return result
}

// ---------- 小工具 ----------

// unquote 去掉值两端引号，并把 YAML 双引号串里的 \\ 还原为单反斜杠
// （Windows 路径在 YAML 里必须写成 "C:\\Users\\..."，否则 \U 会被当转义）。
func unquote(s string) string {
	if len(s) >= 2 {
		if (s[0] == '"' && s[len(s)-1] == '"') || (s[0] == '\'' && s[len(s)-1] == '\'') {
			inner := s[1 : len(s)-1]
			if s[0] == '"' {
				inner = strings.ReplaceAll(inner, `\\`, `\`)
			}
			return inner
		}
	}
	return s
}

// boolStr 布尔的中文展示（配置项给人看，不用 Go 的 true/false）。
func boolStr(b bool) string {
	if b {
		return "true"
	}
	return "false"
}

// splitList 把逗号分隔的配置值拆成切片（去掉空项与首尾空白）。
// 留空 / 全是分隔符时返回 nil——调用方据此判断「未配置」而不是「配了一个空串」。
func splitList(s string) []string {
	var out []string
	for _, part := range strings.Split(s, ",") {
		if p := strings.TrimSpace(part); p != "" {
			out = append(out, p)
		}
	}
	return out
}

// mask 脱敏。
func mask(s string) string {
	if s == "" {
		return "（未设置）"
	}
	return "*****"
}

func or(s, fallback string) string {
	if s == "" {
		return fallback
	}
	return s
}

func atoi(s string) int {
	n := 0
	for _, r := range strings.TrimSpace(s) {
		if r < '0' || r > '9' {
			if r == '-' || r == '+' {
				continue
			}
			break
		}
		n = n*10 + int(r-'0')
	}
	if strings.HasPrefix(strings.TrimSpace(s), "-") {
		return -n
	}
	return n
}

func atof(s string) float64 {
	s = strings.TrimSpace(s)
	neg := strings.HasPrefix(s, "-")
	if neg {
		s = s[1:]
	}
	intPart, fracPart, _ := strings.Cut(s, ".")
	whole := float64(atoi(intPart))
	frac := 0.0
	scale := 1.0
	for _, r := range fracPart {
		if r < '0' || r > '9' {
			break
		}
		scale *= 10
		frac = frac*10 + float64(r-'0')
	}
	result := whole + frac/scale
	if neg {
		return -result
	}
	return result
}

func itoa(n int) string     { return fmt.Sprintf("%d", n) }
func ftoa(f float64) string { return fmt.Sprintf("%.2f", f) }
