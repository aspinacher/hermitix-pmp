// Command hermitix-orbit-tool 是 hermitix-orbit 辅助工具的统一入口（Go 版）。
//
// 定位（对齐用户要求，而非「只做配置读取」）：
//   - 直接替代 python scripts/run_tool.py --task <任务> 的功能；
//   - 辅助大模型开发当前项目：llm-context 导出脱敏项目上下文快照；
//   - 功能测试：smoke / api-smoke 起服务并把关键接口走一遍。
//
// 用法：
//
//	hermitix-orbit-tool <任务> [参数…]
//	hermitix-orbit-tool config show | get <key> | export --format env|json|shell | validate | where | init | schema
//	hermitix-orbit-tool llm-context [--format json|markdown]
//	hermitix-orbit-tool help
package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/bg"
	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/llm"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/tasks"
)

func main() {
	args := os.Args[1:]
	if len(args) == 0 {
		printHelp(os.Stdout)
		os.Exit(1)
	}

	name, rest := splitTaskName(args)
	if name == "" {
		printHelp(os.Stdout)
		os.Exit(1)
	}

	switch name {
	case "help", "-h", "--help", "list", "--list":
		printHelp(os.Stdout)
		return
	case "config":
		os.Exit(runConfig(rest))
	case "llm-context":
		os.Exit(runLLMContext(rest))
	case "bg":
		os.Exit(runBackground(rest))
	case "shd":
		os.Exit(runScheduledDetached(rest))
	case "status":
		os.Exit(runStatus(rest))
	default:
		// 命令行标志（--app.port=18099 / --profile container / --config PATH）
		// 统一在这里解析成 config.Option，任务内部直接 config.Load(opts...) 即可生效
		opts, positional := parseFlags(rest)
		// **后台任务的子进程**：退出前把真实退出码写进状态文件。
		// 父进程不等它，所以「跑完没有、成没成」只能靠这个文件回答——
		// 绝不能拿「进程没了」当成功。
		if statusPath := os.Getenv(bg.StatusEnvVar); statusPath != "" {
			// shd 的内层进程：自报真实 pid（占位 pid=0 由 shd 写入，见 bg.BuildShdBat）
			if pidPath := os.Getenv(bg.ShdPidFileEnv); pidPath != "" {
				_ = bg.AdoptShdPid(pidPath, os.Getenv(bg.ShdRunFileEnv), os.Getpid())
			}
			code := runTask(name, opts, positional)
			_ = bg.WriteExit(statusPath, code)
			os.Exit(code)
		}
		os.Exit(runTask(name, opts, positional))
	}
}

// runTask 跑一条任务并把错误转成退出码（0 = 成功）。
func runTask(name string, opts []config.Option, positional []string) int {
	if err := tasks.RunArgs(name, opts, positional); err != nil {
		report.Fail("%s", err)
		return 1
	}
	return 0
}

// ---------- bg / status 子命令 ----------

// runBackground 把一条任务丢到后台跑，**立刻返回**。
//
// 用法：hermitix-orbit-tool bg <任务名> [参数…] [--as 名字]
//   hermitix-orbit-tool bg deploy --fresh --as deploy1
//   hermitix-orbit-tool bg api_smoke --base http://localhost:8080
//
// 为什么需要：部署（1m41s）与全量测试（5–9min）都是长任务，前台跑会把开发卡住。
// 起完就能接着改代码；跑得怎么样用 `hermitix-orbit-tool status` 查。
func runBackground(args []string) int {
	// `bg kill <名字>` / `bg clean` 是**管理子命令**，不是「起一条后台任务」。
	if len(args) > 0 && (args[0] == "kill" || args[0] == "clean") {
		return runBackgroundAdmin(args[0], args[1:])
	}

	// --as <名字> 是给这次后台任务起的名（默认取任务名）；要单独摘出来，
	// 别让它混进任务的参数里。
	var name string
	var rest []string
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "--as" && i+1 < len(args):
			name = args[i+1]
			i++
		case len(a) > 5 && a[:5] == "--as=":
			name = a[5:]
		default:
			rest = append(rest, a)
		}
	}
	if len(rest) == 0 {
		report.Fail("用法：hermitix-orbit-tool bg <任务> [参数…] [--as 名字]")
		return 1
	}

	// 任务名 + 原样参数 → 重新执行自己的那条命令（后台跑的与前台跑的是同一条）。
	taskArgs := append([]string{rest[0]}, rest[1:]...)
	if name == "" {
		name = rest[0]
	}

	st, err := bg.Start(tasks.RepoRoot(), name, taskArgs)
	if err != nil {
		report.Fail("起后台任务失败：%s", err)
		return 1
	}
	report.Info("后台任务已启动：%s（pid %d）", st.Name, st.PID)
	report.Info("日志：%s", st.LogPath)
	report.Info("查状态：hermitix-orbit-tool status %s", st.Name)
	return 0
}

// runScheduledDetached 把一条任务交给**任务计划程序**跑（独立会话，立刻返回）。
//
// 用法：hermitix-orbit-tool shd <任务名> [参数…] [--as 名字]
//   hermitix-orbit-tool shd test --as s106-test2
//
// 与 bg 的差别：bg 起的子进程挂在本会话的进程树上——**会话一退出就被连坐**
// （2026-11-12 实测：DSH 会话里 `bg test` 中途没了，全量 mvn test 5–9 分钟跑不完）。
// shd 把任务注册成一次性计划任务（Task Scheduler 独立会话），会话退出杀不到它；
// 退出码依旧由内层进程自报（同一套状态文件，`hermitix-orbit-tool status` 三态照常）。
func runScheduledDetached(args []string) int {
	var name string
	var rest []string
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "--as" && i+1 < len(args):
			name = args[i+1]
			i++
		case len(a) > 5 && a[:5] == "--as=":
			name = a[5:]
		default:
			rest = append(rest, a)
		}
	}
	if len(rest) == 0 {
		report.Fail("用法：hermitix-orbit-tool shd <任务> [参数…] [--as 名字]")
		return 1
	}
	taskArgs := append([]string{rest[0]}, rest[1:]...)
	if name == "" {
		name = rest[0]
	}
	exe, err := os.Executable()
	if err != nil {
		report.Fail("定位当前可执行文件失败：%s", err)
		return 1
	}
	paths, content, err := bg.BuildShdScript(tasks.RepoRoot(), exe, name, taskArgs)
	if err != nil {
		report.Fail("生成计划任务脚本失败：%s", err)
		return 1
	}
	if err := os.WriteFile(paths.Script, []byte(content), 0o644); err != nil {
		report.Fail("写计划任务脚本失败：%s", err)
		return 1
	}
	// .run 占位：内层进程启动时据此补全真实 pid（HERMITIX_SHD_RUNFILE 约定）
	placeholder := bg.Run{Name: name, Task: taskArgs[0], Args: taskArgs[1:], StartedAt: time.Now()}
	if err := bg.WriteRun(paths.Run, placeholder); err != nil {
		report.Fail("写 run 元信息失败：%s", err)
		return 1
	}
	tn := paths.TaskName
	if out, err := exec.Command("schtasks", "/create", "/tn", tn, "/tr", paths.TaskCommand, "/sc", "once", "/st", "23:59", "/f").CombinedOutput(); err != nil {
		report.Fail("注册计划任务失败：%s（%s）", err, strings.TrimSpace(string(out)))
		return 1
	}
	if out, err := exec.Command("schtasks", "/run", "/tn", tn).CombinedOutput(); err != nil {
		report.Fail("启动计划任务失败：%s（%s）", err, strings.TrimSpace(string(out)))
		return 1
	}
	report.Info("计划任务已启动：%s（独立会话，本会话退出不影响）", tn)
	report.Info("日志：%s", paths.Log)
	report.Info("查状态：hermitix-orbit-tool status %s", name)
	return 0
}

// runBackgroundAdmin 处理 `bg kill` / `bg clean`。
func runBackgroundAdmin(sub string, args []string) int {
	root := tasks.RepoRoot()
	switch sub {
	case "kill":
		if len(args) == 0 {
			report.Fail("用法：hermitix-orbit-tool bg kill <名字>")
			return 1
		}
		for _, n := range args {
			if err := bg.Kill(root, n); err != nil {
				report.Fail("%s", err)
				return 1
			}
			report.Info("已停掉后台任务：%s", n)
		}
		return 0
	case "clean":
		n, err := bg.Clean(root)
		if err != nil {
			report.Fail("清理失败：%s", err)
			return 1
		}
		report.Info("已清理 %d 个已结束任务的状态文件（日志保留）", n)
		return 0
	}
	return 1
}

// runStatus 查后台任务状态。
//
// 用法：hermitix-orbit-tool status [名字…]
//   不带名字 → 列出全部后台任务
//   带名字 → 详查那一个（含真实退出码）
func runStatus(args []string) int {
	root := tasks.RepoRoot()
	var names []string
	for _, a := range args {
		if strings.HasPrefix(a, "-") {
			continue
		}
		names = append(names, a)
	}

	if len(names) == 0 {
		list, err := bg.List(root)
		if err != nil {
			report.Fail("列后台任务失败：%s", err)
			return 1
		}
		if len(list) == 0 {
			report.Info("没有后台任务")
			return 0
		}
		fmt.Println("名字                 状态                          退出码  启动时刻")
		for _, st := range list {
			code := "-"
			if st.HasExit {
				code = strconv.Itoa(st.ExitCode)
			}
			fmt.Printf("%-20s %-29s %-7s %s\n",
				st.Name, st.State(), code, st.StartedAt.Format("2006-01-02 15:04:05"))
		}
		return 0
	}

	failed := 0
	for _, n := range names {
		st, err := bg.Lookup(root, n)
		if err != nil {
			report.Fail("%s", err)
			failed++
			continue
		}
		fmt.Printf("[%s] %s\n", st.Name, st.State())
		fmt.Printf("  任务：%s %s\n", st.Task, strings.Join(st.Args, " "))
		fmt.Printf("  pid：%d\n", st.PID)
		fmt.Printf("  日志：%s\n", st.LogPath)
		if st.HasExit {
			fmt.Printf("  退出码：%d\n", st.ExitCode)
			fmt.Printf("  结束时刻：%s\n", st.FinishedAt.Format("2006-01-02 15:04:05"))
		}
		if st.HasExit && st.ExitCode != 0 {
			failed++
		}
	}
	if failed > 0 {
		return 1
	}
	return 0
}

// splitTaskName 从参数里分出「任务名」与「其余参数」。
//
// 任务名通常是第一个参数，但命令行标志允许出现在它**前面**
// （`--profile container build` 与 `build --profile container` 都该能用），
// 故这里找第一个「既不是标志、也不是标志取值」的参数作任务名。
func splitTaskName(args []string) (string, []string) {
	for i := 0; i < len(args); i++ {
		a := args[i]
		if strings.HasPrefix(a, "-") {
			// `--key value`（无等号）的取值要跳过，它同样不以 - 开头
			if !strings.Contains(a, "=") && i+1 < len(args) && !strings.HasPrefix(args[i+1], "-") {
				i++
			}
			continue
		}
		rest := make([]string, 0, len(args)-1)
		rest = append(rest, args[:i]...)
		rest = append(rest, args[i+1:]...)
		return a, rest
	}
	return "", args
}

func printHelp(out *os.File) {
	fmt.Fprintln(out, "hermitix-orbit-tool — hermitix-orbit 辅助工具（T-20：全任务 Go 原生）")
	fmt.Fprintln(out)
	fmt.Fprintln(out, "用法：hermitix-orbit-tool <任务|子命令> [参数…]")
	fmt.Fprintln(out)
	fmt.Fprintln(out, "已迁移的任务：")
	for _, name := range tasks.KnownTasks() {
		fmt.Fprintf(out, "  %-14s %s\n", name, tasks.Desc(name))
	}
	fmt.Fprintln(out)
	fmt.Fprintln(out, "子命令：")
	fmt.Fprintln(out, "  config       配置读取：show / get / export / validate / where / init / schema")
	fmt.Fprintln(out, "  llm-context  导出脱敏后的项目上下文快照（供大模型读取）")
	fmt.Fprintln(out, "  bg           把一条任务丢后台跑：bg <任务> [参数…] [--as 名字]（立刻返回，不阻塞开发）")
	fmt.Fprintln(out, "  shd          同 bg，但走**计划任务独立会话**（会话退出/连坐杀不掉；长任务托底）")
	fmt.Fprintln(out, "  status       查后台任务状态：status [名字…]（不带名字＝列出全部）")
	fmt.Fprintln(out, "  bg kill      停掉一个后台任务：bg kill <名字>")
	fmt.Fprintln(out, "  bg clean     清掉已结束后台任务的状态文件（留日志）")
	fmt.Fprintln(out, "  help         本帮助")
	fmt.Fprintln(out)
	fmt.Fprintln(out, "所有任务均为 Go 原生实现（T-20）；未知任务见 --list")
	fmt.Fprintln(out)
	fmt.Fprintln(out, "配置来源（优先级低到高）：默认值 < config/defaults.yaml < config/local.yaml")
	fmt.Fprintln(out, "                < 环境变量 HERMITIX_* < 命令行 --section.key=value")
	fmt.Fprintln(out, "Profile：--profile dev|container|ci（收编「本机 localhost:8080」与「容器 app:8080」）")
}

// ---------- config 子命令 ----------

func runConfig(args []string) int {
	// 配置标志同样允许出现在子命令前（`config --profile container show`）
	sub, rest := splitTaskName(args)
	if sub == "" {
		report.Fail("config 需要子命令：show | get <key> | export | validate | where | init | schema")
		return 1
	}

	opts, positional := parseFlags(rest)
	cfg, err := config.Load(opts...)
	if err != nil {
		report.Fail("加载配置失败：%s", err)
		return 1
	}

	switch sub {
	case "show":
		fmt.Print(cfg.Show())
		return 0
	case "get":
		if len(positional) == 0 {
			report.Fail("config get 需要一个键，如：hermitix-orbit-tool config get app.baseUrl")
			return 1
		}
		key := positional[0]
		section, field, ok := strings.Cut(key, ".")
		if !ok {
			report.Fail("键必须是 section.key 形式：%s", key)
			return 1
		}
		value, ok := cfg.Get(section, field)
		if !ok {
			report.Fail("未找到配置键：%s", key)
			return 1
		}
		fmt.Println(value)
		return 0
	case "export":
		format := "env"
		if v := flagValue(rest, "--format"); v != "" {
			format = v
		}
		out, err := cfg.Export(format)
		if err != nil {
			report.Fail("%s", err)
			return 1
		}
		fmt.Print(out)
		return 0
	case "validate":
		if err := cfg.Validate(); err != nil {
			report.Fail("%s", err)
			return 1
		}
		report.Info("配置校验通过")
		return 0
	case "where":
		fmt.Print(cfg.Where())
		return 0
	case "init":
		return configInit()
	case "schema":
		fmt.Print(config.SchemaJSON())
		return 0
	default:
		report.Fail("未知 config 子命令：%s（可用：show / get / export / validate / where / init / schema）", sub)
		return 1
	}
}

// configInit 生成 config/local.yaml 模板。
func configInit() int {
	target := "config/local.yaml"
	if isFile(target) {
		report.Info("%s 已存在，未覆盖", target)
		return 0
	}
	if err := os.MkdirAll("config", 0o755); err != nil {
		report.Fail("创建 config 目录失败：%s", err)
		return 1
	}
	content := `# hermitix-orbit 辅助工具本机特有配置（不入库，.gitignore 已屏蔽）
# 用法：按本机实际情况填写；优先级高于 config/defaults.yaml，低于环境变量。

build:
  javaHome: "C:\\Users\\aspinacher\\.jdks\\graalvm-ce-17.0.9"
  mavenHome: "D:\\SoftWare\\apache-maven"

app:
  baseUrl: "http://localhost:8080"
  port: 18080
  jarPath: "target/hermitix-orbit.jar"

smoke:
  defaultPort: 18082
  waitSec: 90

agent:
  user: "perf-agent"
  # 口令是敏感项：建议留空，改用环境变量 HERMITIX_AGENT_PASSWORD
  password: ""

llm:
  usageLog: "logs/llm_usage.csv"
`
	if err := os.WriteFile(target, []byte(content), 0o644); err != nil {
		report.Fail("写入 %s 失败：%s", target, err)
		return 1
	}
	report.Info("已生成 %s（不入库），请按本机实际情况填写", target)
	return 0
}

// ---------- llm-context 子命令 ----------

func runLLMContext(args []string) int {
	opts, _ := parseFlags(args)
	cfg, err := config.Load(opts...)
	if err != nil {
		report.Fail("加载配置失败：%s", err)
		return 1
	}
	format := "json"
	if v := flagValue(args, "--format"); v != "" {
		format = v
	}
	if err := llm.EmitContext(cfg, format); err != nil {
		report.Fail("%s", err)
		return 1
	}
	return 0
}

// ---------- 命令行解析 ----------

// parseFlags 分离命令行标志与位置参数，返回 config.Option 列表。
//
// 只认**配置类**标志：--profile / --config / --section.key=value（形如 app.port=18099）。
// 任务自有参数（--top 5 / --lines / --base X / --min 80）**原样留在 positional 里**
// 交给任务自己解析——否则 --top 5 会被误当成配置键吃掉。
func parseFlags(args []string) ([]config.Option, []string) {
	var opts []config.Option
	var positional []string
	for i := 0; i < len(args); i++ {
		arg := args[i]
		switch {
		case arg == "--profile" && i+1 < len(args):
			opts = append(opts, config.WithProfile(args[i+1]))
			i++
		case strings.HasPrefix(arg, "--profile="):
			opts = append(opts, config.WithProfile(strings.TrimPrefix(arg, "--profile=")))
		case arg == "--config" && i+1 < len(args):
			opts = append(opts, config.WithConfigPath(args[i+1]))
			i++
		case strings.HasPrefix(arg, "--config="):
			opts = append(opts, config.WithConfigPath(strings.TrimPrefix(arg, "--config=")))
		case isConfigFlag(arg):
			// 形如 --app.port=18099 或 --app.port 18099
			kv := strings.TrimPrefix(arg, "--")
			if !strings.Contains(kv, "=") && i+1 < len(args) {
				opts = append(opts, config.WithFlag(kv+"="+args[i+1]))
				i++
				continue
			}
			opts = append(opts, config.WithFlag(kv))
		default:
			positional = append(positional, arg)
		}
	}
	return opts, positional
}

// isConfigFlag 判断是否为配置类标志（--app.port / --app.port=18099）。
// section 白名单问 config 包要（单一事实源），避免新增段时漏更新。
func isConfigFlag(arg string) bool {
	if !strings.HasPrefix(arg, "--") {
		return false
	}
	kv := strings.TrimPrefix(arg, "--")
	key := kv
	if eq := strings.Index(kv, "="); eq >= 0 {
		key = kv[:eq]
	}
	section, _, ok := strings.Cut(key, ".")
	if !ok {
		return key == "profile" // --profile 已单独处理，这里兜底
	}
	return config.IsSection(section)
}

// flagValue 取某个标志的值（支持 "--k v" 与 "--k=v"）。
func flagValue(args []string, name string) string {
	for i := 0; i < len(args); i++ {
		if args[i] == name && i+1 < len(args) {
			return args[i+1]
		}
		if strings.HasPrefix(args[i], name+"=") {
			return strings.TrimPrefix(args[i], name+"=")
		}
	}
	return ""
}

func isFile(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}

var _ = errors.New
