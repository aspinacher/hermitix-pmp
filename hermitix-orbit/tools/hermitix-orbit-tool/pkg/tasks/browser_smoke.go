package tasks

import (
	"fmt"
	"path/filepath"
	"strings"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// browser_smoke：打**已部署的服务**，真的开一个浏览器跑 Playwright 脚本。
//
// 2026-10-17 起：自动化测试一律打容器里的服务（--base 必填），本机不再起进程
// ——本地起的服务与容器形态有偏差（中间件、环境变量、插件装载路径、方言执行），
// 而这些恰是自动化测试要验的对象。
//
// 与 api_smoke 的分工：那个直接打接口，这个验前端在真实浏览器里的行为
// （登录、菜单渲染、新建数据、权限显隐、控制台无告警）。接口对不代表页面对——
// 字段名、路由、上下文都可能错，只有浏览器跑一遍才知道。
//
// 实现走子进程（node e2e/*.mjs），**不引 WebDriver 依赖**：本工具保持零外部
// 依赖，而 Playwright 是 Node 生态，硬翻译成 Go 只会拖一堆依赖进来。
type browserSmokeTask struct{}

func (browserSmokeTask) Run(opts []config.Option) error {
	return runBrowserSmoke(opts, nil)
}

func (browserSmokeTask) RunWith(opts []config.Option, args []string) error {
	return runBrowserSmoke(opts, args)
}

func (browserSmokeTask) Desc() string {
	return "打已部署服务跑浏览器端到端（Playwright，子进程）；--base 必填；--shots 顺带截全量页面图"
}

func init() { Register("browser_smoke", browserSmokeTask{}) }

// e2eScenarios 场景名 → 前端里的脚本路径（相对 app/frontend）。
var e2eScenarios = map[string]string{
	"smoke":   "e2e/shell-smoke.mjs",
	"builtin": "e2e/shell-builtin-pages.mjs",
	// S-232：主题切换（白天/黑夜/跟随系统 + 多主色）+ 跨源预检。
	// **跨源要在真容器验**——单测只能验判定逻辑，真 Jetty 下预检会不会被别的层拦掉，
	// 只有真环境验得到（CLAUDE.md 第 3 条）。
	"theme": "e2e/verify-s232-theme.mjs",
	// S-225：挡板管理列表页（列表 → 点进去是 IDE，上下文不能选错挡板）。
	"mocklist": "e2e/verify-s225-mock-list.mjs",
	// S-232 P4：页面按配置组装（配置 → 版面 → 块真的能拼出页面）。
	"composed": "e2e/verify-s232-composed.mjs",
}

func runBrowserSmoke(_ []config.Option, args []string) error {
	// 不再 Load config：配置只为起本地服务用，现在打的是外部已部署服务。
	// 签名保留 opts 是 task 接口约定（Run(opts []config.Option)）。
	scenario := flagOr(args, "--scenario", "smoke")
	script, ok := e2eScenarios[scenario]
	if !ok {
		names := make([]string, 0, len(e2eScenarios))
		for k := range e2eScenarios {
			names = append(names, k)
		}
		return fmt.Errorf("未知场景 %q（可用：%s）", scenario, strings.Join(names, " / "))
	}
	frontend := filepath.Join(RepoRoot(), "app", "frontend")
	scriptPath := filepath.Join(frontend, script)
	if !isDir(filepath.Join(frontend, "node_modules")) {
		return fmt.Errorf("前端依赖未安装：先执行 cd app/frontend && npm ci")
	}
	if !isFile(scriptPath) {
		return fmt.Errorf("找不到 e2e 脚本：%s", script)
	}

	// --base 必填：不再本机起服务。
	targetBase := strings.TrimSpace(flagOr(args, "--base", ""))
	if targetBase == "" {
		return fmt.Errorf("自动化测试必须打已部署的服务：请先 --task deploy 起容器，" +
			"再把地址用 --base 传进来（容器内用 http://app:8080，宿主机用 http://localhost:8080）")
	}
	targetBase = strings.TrimRight(targetBase, "/")

	report.Header("浏览器端到端（" + scenario + "）→ " + targetBase)
	node := "node"
	if isWindows() {
		node = "node.exe"
	}
	// --shots / --shots-only 透传给 e2e 脚本（脚本自己解析 process.argv）。
	// 只对 smoke 场景有效（shell-smoke.mjs 才有截图钩子）；builtin 场景的脚本不解析参数，多传也无害。
	// 默认**不**传：冒烟主职责是验功能，截图是额外产物、还慢 30 多秒，需要时才开。
	nodeArgs := []string{script}
	if hasFlag(args, "--shots") {
		nodeArgs = append(nodeArgs, "--shots")
	}
	if hasFlag(args, "--shots-only") {
		nodeArgs = append(nodeArgs, "--shots-only")
	}
	if err := shell.RunWith([]string{
		"SHELL_URL=" + targetBase,
		"API_URL=" + targetBase,
	}, frontend, node, nodeArgs...); err != nil {
		return fmt.Errorf("端到端未通过（目标 %s）：%w", targetBase, err)
	}
	return nil
}
