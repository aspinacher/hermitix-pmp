// Package tasks 承担 hermitix-orbit 辅助工具的各项任务，目标是逐项替代
// python scripts/run_tool.py 下的 Python 实现。
//
// 采用注册表模式：每个任务是一个 taskImpl，在 init 里注册。
// 尚未迁移的任务不会注册，Run 会给出明确提示而不是静默失败。
package tasks

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// taskImpl 是一个可执行任务。
type taskImpl interface {
	// Run 只吃配置覆盖（绝大多数任务不需要额外参数）
	Run(opts []config.Option) error
	// RunWith 额外透传原始参数（参数型任务用）
	RunWith(opts []config.Option, args []string) error
	Desc() string
}

var registry = map[string]taskImpl{}

// Register 登记一个任务。
func Register(name string, impl taskImpl) {
	registry[name] = impl
}

// Run 执行任务；未迁移的任务返回明确提示。
//
// opts 是 main 已从命令行解析出的配置覆盖（--app.port=18099 之类），
// 任务内部直接 config.Load(opts...) 即可生效——不在各任务里重复解析命令行。
// Run 执行任务；未迁移的任务返回明确提示。
//
// opts 是 main 已从命令行解析出的配置覆盖（--app.port=18099 之类），
// 任务内部直接 config.Load(opts...) 即可生效——不在各任务里重复解析命令行。
func Run(name string, opts []config.Option) error {
	impl, err := lookup(name)
	if err != nil {
		return err
	}
	return impl.Run(opts)
}

// normalizeName 归一化任务名：历史上的任务名用过连字符（api-smoke / build-plugin），
// 现在统一为下划线（与 Python 侧 scripts/run_tool.py 的拼写一致，免得两套写法）。
// 仍接受连字符输入，避免旧 CI / 旧文档里的调用突然失效。
func normalizeName(name string) string {
	return strings.ReplaceAll(name, "-", "_")
}

// lookup 取任务实现；找不到时给出「Python-only / 待迁」的明确区分。
func lookup(name string) (taskImpl, error) {
	if impl, ok := registry[normalizeName(name)]; ok {
		return impl, nil
	}
	// 未迁移的 Python-only 任务：说清它是项目专有还是待迁
	return nil, fmt.Errorf("未知任务 %q（全部任务均为 Go 原生实现，见 --list）", name)
}


// RunArgs 执行任务并透传原始参数（供需要自行解析参数的任务用）。
func RunArgs(name string, opts []config.Option, args []string) error {
	impl, err := lookup(name)
	if err != nil {
		return err
	}
	return impl.RunWith(opts, args)
}

// KnownTasks 返回已迁移的任务名（排序）。
func KnownTasks() []string {
	names := make([]string, 0, len(registry))
	for n := range registry {
		names = append(names, n)
	}
	sortStrings(names)
	return names
}

// Desc 返回任务描述。
func Desc(name string) string {
	if impl, ok := registry[name]; ok {
		return impl.Desc()
	}
	return ""
}

func sortStrings(s []string) {
	for i := 1; i < len(s); i++ {
		for j := i; j > 0 && s[j] < s[j-1]; j-- {
			s[j], s[j-1] = s[j-1], s[j]
		}
	}
}

// ---------- 公共能力 ----------

// RepoRoot 向上查找含 pom.xml 的目录作为仓库根。
func RepoRoot() string {
	wd, err := os.Getwd()
	if err != nil {
		return "."
	}
	dir := wd
	for i := 0; i < 8; i++ {
		if isFile(filepath.Join(dir, "pom.xml")) {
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

func isFile(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}

func isWindows() bool { return os.PathSeparator == '\\' }

// javaBin 返回 java 可执行文件（Windows 补 .exe）。
// 解析顺序：build.javaHome/bin/<name> → PATH 上的 <name>。
// javaHome 留空是**正常配置**（本机值不入库），此时用 PATH——换项目/CI 上
// JDK 通常就在 PATH 里，不必人人写一份 local.yaml。
func javaBin(javaHome string) (string, error) {
	name := "java"
	if isWindows() {
		name = "java.exe"
	}
	return resolveTool(javaHome, name, "build.javaHome")
}

// mavenBin 返回 Maven 可执行文件（Windows 补 .cmd），解析顺序同 javaBin。
func mavenBin(mavenHome string) (string, error) {
	name := "mvn"
	if isWindows() {
		name = "mvn.cmd"
	}
	return resolveTool(mavenHome, name, "build.mavenHome")
}

// resolveTool 定位外部工具：优先用配置的 home（<home>/bin/<name>），
// home 为空或该处不存在时回落 PATH。仍找不到则返回 error 并说清去哪配。
func resolveTool(home, name, configKey string) (string, error) {
	if home != "" {
		candidate := filepath.Join(home, "bin", name)
		if isFile(candidate) {
			return candidate, nil
		}
	}
	if found, err := exec.LookPath(name); err == nil {
		return found, nil
	}
	shown := home
	if shown == "" {
		shown = "<空>"
	}
	return "", fmt.Errorf(
		"找不到 %s：已试 %s/bin/%s 与 PATH。请在 config/local.yaml 配置 %s，或把 %s 加进 PATH",
		name, shown, name, configKey, name)
}

// mavenEnv 构造带 JAVA_HOME 与 Maven bin 的子进程环境。
func mavenEnv(cfg *config.Config) []string {
	env := os.Environ()
	javaHome := cfg.Build.JavaHome
	if javaHome != "" {
		env = append(env, "JAVA_HOME="+javaHome)
	}
	// PATH 前置 JDK/Maven bin，保证子进程用的是指定版本
	entries := []string{}
	if javaHome != "" {
		entries = append(entries, filepath.Join(javaHome, "bin"))
	}
	if cfg.Build.MavenHome != "" {
		entries = append(entries, filepath.Join(cfg.Build.MavenHome, "bin"))
	}
	if len(entries) > 0 {
		env = append(env, "PATH="+strings.Join(entries, string(os.PathListSeparator))+string(os.PathListSeparator)+os.Getenv("PATH"))
	}
	return env
}

// runMaven 执行 Maven 命令（输出直接透传，便于看进度）。
func runMaven(cfg *config.Config, args ...string) error {
	mvn, err := mavenBin(cfg.Build.MavenHome)
	if err != nil {
		return err
	}
	cmd := exec.Command(mvn, args...)
	cmd.Env = mavenEnv(cfg)
	cmd.Dir = RepoRoot()
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	report.Info("执行：%s %s", cmd.Path, strings.Join(args, " "))
	return cmd.Run()
}

// ---------- 任务：build / test / package ----------

type mavenTask struct {
	args []string
	info string
	desc string
	// changedAware 为真表示这个任务认 `--changed`（按改动面缩小范围）。
	changedAware bool
}

func (t mavenTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	report.Info("%s", t.info)
	return runMaven(cfg, t.args...)
}

// RunWith：Maven 任务一般不吃额外参数，但**认 `--changed` 的**要按改动面缩小范围。
func (t mavenTask) RunWith(opts []config.Option, args []string) error {
	if !t.changedAware || !hasFlag(args, "--changed") {
		return t.Run(opts)
	}
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	// 改动面 → 受影响的插件 → 它们的测试类
	ids, err := changedPluginIDs(flagValue(args, "--base"))
	if err != nil {
		return err
	}
	classes := changedTestSelector(ids)
	if len(classes) == 0 {
		report.Info("改动面涉及 %d 个插件，但没定位到对应的测试类 → 跑全量", len(ids))
		report.Info("%s", t.info)
		return runMaven(cfg, t.args...)
	}
	report.Info("%s", t.info)
	report.Info("按改动面只跑 %d 个测试类（插件 %s）", len(classes), strings.Join(ids, ", "))
	return runMaven(cfg, append([]string{"-Dtest=" + strings.Join(classes, ",")}, t.args...)...)
}

func (t mavenTask) Desc() string { return t.desc }

func init() {
	Register("build", mavenTask{
		args: []string{"compile"},
		info: "编译主代码（mvn compile）",
		desc: "Maven 编译主代码",
	})
	Register("test", mavenTask{
		args:         []string{"test"},
		info:         "运行全部单元测试（mvn test，真 SQLite + 真内核/插件 SQL 目录；MySQL 仅驱动在依赖，测试未接线——S-238③）",
		desc:         "运行全部单元测试（--changed 只跑改动面涉及的测试类）",
		changedAware: true,
	})
	// package = **前端构建** + mvn package + build_plugin。
	//
	// 2026-10-17 起镜像**从宿主机读 `plugins/`**（不再容器内 build_plugin，见 Dockerfile 头），
	// 所以「打插件包」必须是 package 的一部分——只跑 mvn package 会让 deploy 拿到旧的
	// 插件 jar（宿主改了插件源码却没重打），而这种错配在运行期才暴露。
	//
	// **前端构建也必须在里面**（S-232 P1，2026-11-09）：Maven **不调用 npm**，
	// 前端产物只靠人肉 `npm run build` ⇒ 改了前端却没跑 build 时，**打进 jar 的是旧产物**，
	// 界面没变而**没有任何报错**（连 deploy 的指纹核对都挡不住——jar 指纹是对的、前端是旧的）。
	//
	// **-DskipTests**：打包不跑全量测试（那是 `test` 任务的事，且是最慢的一段，S-22）。
	Register("package", composeTask{
		steps: []taskStep{
			{"构建前端产物（npm ci + vite build）", func(cfg *config.Config) error {
				return runBuildFrontend(nil)
			}},
			{"打包可执行 jar（mvn package -DskipTests）", func(cfg *config.Config) error {
				return runMaven(cfg, "-DskipTests", "package")
			}},
			{"生成插件产物（target/plugins/<id>.jar）", func(cfg *config.Config) error {
				return runBuildPlugin("", "", "")
			}},
		},
		desc: "构建前端 + 打包可执行 jar + 生成插件产物",
	})
}

// ---------- 任务：smoke ----------

type smokeTask struct{}

func (smokeTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	return runSmoke(cfg)
}

func (smokeTask) RunWith(opts []config.Option, _ []string) error { return smokeTask{}.Run(opts) }

func (smokeTask) Desc() string { return "起打包产物做接口冒烟" }

func init() { Register("smoke", smokeTask{}) }

// runSmoke 起 jar → 等就绪 → 注册/登录 → 打关键接口 → 收尾杀进程。
func runSmoke(cfg *config.Config) error {
	root := RepoRoot()
	jarPath := cfg.App.JarPath
	if !filepath.IsAbs(jarPath) {
		jarPath = filepath.Join(root, jarPath)
	}
	if !isFile(jarPath) {
		return fmt.Errorf("未找到打包产物：%s（先执行 --task package）", jarPath)
	}
	port := cfg.App.Port
	baseURL := fmt.Sprintf("http://127.0.0.1:%d", port)

	// 一次性数据库：内核建表脚本是 create table if not exists，拿旧库跑会缺列报错
	dbPath := filepath.Join(root, "target", "smoke.db")
	for _, suffix := range []string{"", "-wal", "-shm"} {
		_ = os.Remove(dbPath + suffix)
	}
	// SQLite JDBC 在 Windows 上要正斜杠，反斜杠会 SQLITE_CANTOPEN
	dbURL := "jdbc:sqlite:" + filepath.ToSlash(dbPath)

	env := os.Environ()
	env = append(env, "SERVER_PORT="+itoa(port))
	env = append(env, "DB_URL="+dbURL)
	env = append(env, "PLUGIN_DIR="+filepath.Join(root, "target", "plugins"))
	if cfg.Build.JavaHome != "" {
		env = append(env, "JAVA_HOME="+cfg.Build.JavaHome)
	}

	logPath := filepath.Join(root, "target", "smoke.log")
	logFile, err := os.Create(logPath)
	if err != nil {
		return fmt.Errorf("创建日志文件失败: %w", err)
	}
	defer func() { _ = logFile.Close() }()

	report.Info("启动应用（%s，端口 %d）…", filepath.Base(jarPath), port)
	java, err := javaBin(cfg.Build.JavaHome)
	if err != nil {
		return err
	}
	cmd := exec.Command(java, "-jar", jarPath)
	cmd.Env = env
	cmd.Dir = root
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("启动应用失败: %w", err)
	}
	defer func() {
		if cmd.Process != nil {
			_ = cmd.Process.Kill()
		}
	}()

	report.Info("等待服务就绪（最多 %d 秒，全插件装载约 30-40 秒）…", cfg.Smoke.WaitSec)
	if !waitReady(baseURL, cfg.Smoke.WaitSec) {
		return fmt.Errorf("服务未在 %d 秒内就绪，日志见 %s", cfg.Smoke.WaitSec, logPath)
	}
	// 端口上可能是别的进程（Docker/WSL 端口转发、别人起的服务），
	// 它们的 /health 不一定长我们这样。先探一下系统信息，确认是自己人再往下走。
	if err := assertOwnService(baseURL); err != nil {
		return fmt.Errorf("端口 %d 上不像 hermitix-orbit 服务：%w（日志见 %s）", port, err, logPath)
	}
	report.Info("服务已就绪")

	token, err := login(baseURL)
	if err != nil {
		return fmt.Errorf("管理员登录失败: %w", err)
	}
	report.Info("已登录（Bearer 令牌 %d 字符）", len(token))

	results := smokeChecks(baseURL, token)
	failed := report.Summary(results)
	if failed > 0 {
		return fmt.Errorf("%d 项冒烟未通过，服务日志见 %s", failed, logPath)
	}
	report.Info("冒烟全部通过")
	return nil
}

// smokeChecks 打关键接口并逐条断言。
func smokeChecks(baseURL, token string) []report.Result {
	client := http.NewClient(15 * time.Second)
	auth := map[string]string{"Authorization": "Bearer " + token}

	checks := []struct {
		label      string
		path       string
		wantStatus int
		wantBody   string
		withAuth   bool
	}{
		{"健康检查（匿名）", "/health", 200, `"status":"UP"`, false},
		{"系统信息", "/api/v1/system/info", 200, `"code":0`, true},
		{"插件列表", "/api/v1/plugins", 200, `"code":0`, true},
		{"插件菜单", "/api/v1/plugins/menus", 200, `"code":0`, true},
		{"前端路由", "/api/v1/plugins/frontends", 200, `"code":0`, true},
		{"基础配置", "/api/v1/system/config", 200, `"code":0`, true},
		{"未认证应 401", "/api/v1/auth/me", 401, `"code":1002`, false},
	}

	var results []report.Result
	for _, c := range checks {
		headers := map[string]string{}
		if c.withAuth {
			headers = auth
		}
		resp, err := client.Get(baseURL+c.path, headers)
		if err != nil {
			results = append(results, report.Check(c.label, false, "请求异常："+err.Error()))
			continue
		}
		compact := strings.ReplaceAll(resp.RawBody, " ", "")
		ok := resp.StatusCode == c.wantStatus && strings.Contains(compact, strings.ReplaceAll(c.wantBody, " ", ""))
		detail := fmt.Sprintf("HTTP %d", resp.StatusCode)
		if !ok {
			preview := resp.RawBody
			if len(preview) > 200 {
				preview = preview[:200] + "…"
			}
			detail = fmt.Sprintf("期望 HTTP %d 且含 %s；实际 HTTP %d，body=%s",
				c.wantStatus, c.wantBody, resp.StatusCode, preview)
		}
		results = append(results, report.Check(c.label, ok, detail))
	}

	// 页面托管：前端构建过则回退 index.html，没构建则是明确 404
	resp, err := client.Get(baseURL+"/cases", nil)
	switch {
	case err != nil:
		results = append(results, report.Check("页面托管", false, "请求异常："+err.Error()))
	case resp.StatusCode == 200 && strings.Contains(strings.ReplaceAll(resp.RawBody, " ", ""), `<divid="root">`):
		results = append(results, report.Check("页面托管（SPA 回退）", true, "GET /cases 回退到 index.html"))
	case resp.StatusCode == 404:
		results = append(results, report.Check("页面托管", true, "未托管（前端产物不在 jar 内，属预期）"))
	default:
		results = append(results, report.Check("页面托管", false, fmt.Sprintf("HTTP %d", resp.StatusCode)))
	}
	return results
}

// assertOwnService 确认端口上跑的是 hermitix-orbit 自己，而不是
// Docker/WSL 端口转发或别的服务（那些的 /health 形状不同，或直接回别的东西）。
func assertOwnService(baseURL string) error {
	client := http.NewClient(5 * time.Second)

	// hermitix-orbit 的 /health 一定是 JSON 信封且 data.status == "UP"
	resp, err := client.Get(baseURL+"/health", nil)
	if err != nil {
		return err
	}
	data := http.Data(resp)
	if status, _ := data["status"].(string); status == "UP" {
		return nil
	}

	// 匿名 /setup 也是 hermitix-orbit 独有：一定回 needsSetup / registrationEnabled
	setup, err := client.Get(baseURL+"/api/v1/auth/setup", nil)
	if err != nil {
		return err
	}
	if _, ok := http.Data(setup)["needsSetup"]; ok {
		return nil
	}

	preview := resp.RawBody
	if len(preview) > 200 {
		preview = preview[:200] + "…"
	}
	return fmt.Errorf("/health 未返回 hermitix-orbit 形状的响应（HTTP %d，body=%s）", resp.StatusCode, preview)
}

// waitReady 轮询 /health 直到就绪或超时。
func waitReady(baseURL string, waitSec int) bool {
	client := http.NewClient(2 * time.Second)
	deadline := time.Now().Add(time.Duration(waitSec) * time.Second)
	for time.Now().Before(deadline) {
		if resp, err := client.Get(baseURL+"/health", nil); err == nil && resp.StatusCode == 200 {
			return true
		}
		time.Sleep(2 * time.Second)
	}
	return false
}

// login 确保首个管理员存在并登录，返回 Bearer 令牌。
func login(baseURL string) (string, error) {
	client := http.NewClient(20 * time.Second)
	username := envOr("ADMIN_USER", "admin")
	password := envOr("ADMIN_PASSWORD", "Admin@123456")

	// 平台无内置管理员：首个注册用户即管理员。已有用户时注册会失败，忽略即可。
	_, _ = client.PostJSON(baseURL+"/api/v1/auth/register", map[string]any{
		"username": username,
		"password": password,
		"nickname": "平台管理员",
	}, nil)

	resp, err := client.PostJSON(baseURL+"/api/v1/auth/login", map[string]any{
		"username": username,
		"password": password,
	}, nil)
	if err != nil {
		return "", err
	}
	data := http.Data(resp)
	token, _ := data["accessToken"].(string)
	if token == "" {
		preview := resp.RawBody
		if len(preview) > 300 {
			preview = preview[:300] + "…"
		}
		return "", fmt.Errorf("登录响应未含 accessToken：HTTP %d，body=%s", resp.StatusCode, preview)
	}
	return token, nil
}

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

func itoa(n int) string { return fmt.Sprintf("%d", n) }

// ---------- 复合任务：多个步骤顺序执行 ----------

// taskStep 复合任务的一步：说明 + 动作。
type taskStep struct {
	info string
	run  func(cfg *config.Config) error
}

// composeTask 把若干步骤串成一个任务（任一步失败即中断，不再继续后续步骤）。
//
// 用于「package = mvn package + build_plugin」这类**必须同进同退**的组合：
// 拆成两个任务时，用户漏跑后一个不会有任何提示，而产物已经不完整。
type composeTask struct {
	steps []taskStep
	desc  string
}

func (t composeTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	for _, step := range t.steps {
		report.Info("%s", step.info)
		if err := step.run(cfg); err != nil {
			return err
		}
	}
	return nil
}

func (t composeTask) RunWith(opts []config.Option, _ []string) error {
	return t.Run(opts)
}

func (t composeTask) Desc() string { return t.desc }


// shellOutput 跑一条命令并返回 stdout（TrimSpace）。
func shellOutput(dir string, name string, args ...string) (string, error) {
	cmd := exec.Command(name, args...)
	cmd.Dir = dir
	out, err := cmd.Output()
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(string(out)), nil
}

// dirExists / fileExists：路径存在性判断。
func dirExists(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.IsDir()
}

func fileExists(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}
