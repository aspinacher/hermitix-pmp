package checklang

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"hermitix/hutil/internal/gobuild"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

func pathsRoot() string { return paths.Root }

// probe 一条语言的构建探测器。返回 (命令, 说明, 子目录, 跳过原因)。
//
// **任一路径不可用就明确报"跳过/失败"，不假通过**——这是 Python 版立的设计取舍：
// 静默跳过会让"没测"长得像"测过了"。
type probe struct {
	cmd    []string
	label  string
	subdir string
	skip   string // 非空 = 跳过，并给出原因
}

// cargoPath ~/.cargo/bin/cargo（本机 cargo 不在 PATH，按项目既有做法定位）。
func cargoPath() string {
	home := os.Getenv("USERPROFILE")
	if home == "" {
		home = os.Getenv("HOME")
	}
	return filepath.Join(home, ".cargo", "bin", "cargo.exe")
}

func probeGo() probe {
	exe, err := exec.LookPath("go")
	if err != nil {
		return probe{skip: "未找到 go（PATH 无）"}
	}
	if !fileExists(filepath.Join(langDir("go"), "go.mod")) {
		return probe{skip: "impl/go/go.mod 不存在"}
	}
	// **限并发**（internal/gobuild）：go test 默认按核数并行编译，峰值可达数 GB；
	// 机器余量不足时编译器会 OOM 自杀 → 子进程异常退出 → 上层 Job 清理二次崩溃。
	args := gobuild.GoTestArgs("./...")
	return probe{cmd: append([]string{exe}, args...), label: "go test ./...", subdir: "go"}
}

func probeRust() probe {
	if !fileExists(cargoPath()) {
		return probe{skip: fmt.Sprintf("未找到 cargo（%s 不存在）", cargoPath())}
	}
	if !fileExists(filepath.Join(langDir("rust"), "Cargo.toml")) {
		return probe{skip: "impl/rust/Cargo.toml 不存在"}
	}
	return probe{cmd: []string{cargoPath(), "test", "--offline"}, label: "cargo test --offline", subdir: "rust"}
}

func probeOpenresty() probe {
	// 走 Docker：本机没有 Lua 工具链，但 Docker 里有 openresty 镜像。
	//
	// 这一支**有真实内容**（nginx 入口层 + 与真服务化层的联调测试），所以真跑
	// `tests/nginx_test.sh`——nginx -t 只证明语法对，不证明请求真被剥前缀/转发/透传。
	//
	// 诚实的标签：`lua/wire.lua` 的 LuaJIT **单测**当前**不在此跑**（Python 版同此）。
	// 要并就是把 wire_test.lua 也挂进 nginx_test.sh 前面，属下一次的活。
	need := "tests/nginx_test.sh"
	if !fileExists(filepath.Join(langDir("openresty"), filepath.FromSlash(need))) {
		return probe{skip: fmt.Sprintf("impl/openresty/%s 不存在", need)}
	}
	// 脚本是 POSIX shell 语法（内部用 docker 跑真进程）。Windows 上 sh 不在
	// PATH（DSH/pwsh 环境）——先 LookPath，找不到再试 git-bash 固定安装位；
	// 都没有就诚实 skip（历史：这条检查过去都在 git-bash 终端里跑）。
	shell, err := exec.LookPath("sh")
	if err != nil {
		for _, cand := range []string{
			`C:\Program Files\Git\bin\bash.exe`,
			`C:\Program Files\Git\usr\bin\bash.exe`,
		} {
			if fileExists(cand) {
				shell = cand
				break
			}
		}
	}
	if shell == "" {
		return probe{skip: "未找到 POSIX shell（sh 不在 PATH 且 git-bash 未装）——脚本需 POSIX shell 跑 docker 集成测试"}
	}
	return probe{cmd: []string{shell, need}, label: "docker: nginx 真起进程集成测试", subdir: "openresty"}
}

var probes = map[string]func() probe{
	"go":        probeGo,
	"rust":      probeRust,
	"openresty": probeOpenresty,
}

// channelOrder 固定顺序（map 遍历随机会让每次输出顺序不同，无法与历史比对）。
var channelOrder = []string{"go", "rust", "openresty"}

// Run 入口。
func Run(args []string) int {
	channels := []string{}
	dryRun := false
	anchor := false
	for _, a := range args {
		switch a {
		case "--dry-run":
			dryRun = true
		case "--anchor":
			anchor = true
		case "-h", "--help":
			usage()
			return 0
		default:
			if _, ok := probes[a]; !ok {
				fmt.Fprintf(os.Stderr, "未知通道: %s（可选 go / rust / openresty）\n", a)
				return 2
			}
			channels = append(channels, a)
		}
	}
	if len(channels) == 0 {
		channels = append(channels, channelOrder...)
	}

	// **main 上先指路再退出**——别让三个 probe 各报一次「未找到 go.mod」
	if !requireLangImpl() {
		return 3 // 约定：本分支不适用（check_all 据此判 SKIP）
	}

	if anchor {
		if !checkAnchors() {
			fmt.Println("\n汇总: 契约锚已过期")
			return 1
		}
		fmt.Println("\n汇总: 契约锚与真服务一致")
		return 0
	}

	failed := []string{}
	for _, c := range channels {
		if !check(c, dryRun) {
			failed = append(failed, c)
		}
	}
	// **分支文档滞后检查（gK8 根治）**：非 main 分支上列出 main 已改而本分支
	// 未跟进的共用文档。advisory——不改退出码，让构建结果与文档提醒并存。
	if !dryRun {
		if stale, checked, err := staleSharedDocs(); err != nil {
			fmt.Printf("\n[分支文档滞后检查跳过: %v]\n", err)
		} else if checked && len(stale) > 0 {
			fmt.Printf("\n⚠ 分支文档滞后: %d 个共用文档 main 已改而本分支未跟进:\n", len(stale))
			for _, f := range stale {
				fmt.Println("  - " + f)
			}
			fmt.Println("  修法: git merge main（或 git checkout main -- <文件>）")
		} else if checked {
			fmt.Println("\n✓ 共用文档与 main 同步（无滞后）")
		}
	}

	fmt.Printf("\n汇总: %d/%d 通过", len(channels)-len(failed), len(channels))
	if len(failed) > 0 {
		fmt.Printf("；失败: %s", strings.Join(failed, ", "))
	}
	fmt.Println()
	if len(failed) > 0 {
		fmt.Println("提示：契约变更需同时更新 Java 侧与三条 lang/* 分支（见《多语言重构/02》§1）。")
		return 1
	}
	return 0
}

// check 跑一条语言的原生构建，输出落 `.tmp/lang-check/<channel>.log`。
func check(channel string, dryRun bool) bool {
	p := probes[channel]()
	fmt.Printf("\n=== %s ===\n", channel)

	if p.skip != "" {
		fmt.Printf("  [跳过] %s\n", p.skip)
		return true // 跳过不算失败（但原因要说清，不假通过）
	}
	cwd := langDir(p.subdir)
	if !isDir(cwd) {
		fmt.Printf("  [跳过] 目录不存在: %s\n", cwd)
		return true
	}
	if dryRun {
		fmt.Printf("  [dry-run] 将在 %s 跑: %s\n", cwd, p.label)
		return true
	}

	// 落盘 > 900s 的构建日志（昂贵命令只跑一次、之后读文件）
	logDir := filepath.Join(paths.TmpDir, "lang-check")
	if err := os.MkdirAll(logDir, 0o755); err != nil {
		fmt.Printf("  ✗ 建日志目录失败: %v\n", err)
		return false
	}
	logPath := filepath.Join(logDir, channel+".log")
	fmt.Printf("  构建: %s（日志 %s.log）\n", p.label, channel)

	log, err := os.Create(logPath)
	if err != nil {
		fmt.Printf("  ✗ 建日志失败: %v\n", err)
		return false
	}
	defer log.Close()
	fmt.Fprintf(log, "$ (cd %s) %s\n\n", cwd, strings.Join(p.cmd, " "))

	cmd := exec.Command(p.cmd[0], p.cmd[1:]...)
	cmd.Dir = cwd
	// **内存护栏**：限 Go 编译并行度（GOFLAGS=-p / GOMAXPROCS）——
	// 默认按核数并行编译，峰值可达数 GB；余量不足时编译器 OOM 自杀，
	// 子进程异常退出会连带上层 Job 清理链崩（实测踩过）。
	cmd.Env = gobuild.Env()
	cmd.Stdout = log
	cmd.Stderr = log
	if err := cmd.Start(); err != nil {
		fmt.Printf("  ✗ 启动失败: %v\n", err)
		return false
	}
	// **资源护栏（L3）**：构建进程树挂 Job（内存上限 + KILL_ON_JOB_CLOSE），
	// 与 gobuild.Env() 的限并发（第一道墙）叠加。
	guard := proc.Attach(cmd, p.label)

	// 超时看护：>900s 判失败（Python 版同阈值）。用 timer 而非 context，
	// 超时时要把进程树也收掉，否则 Go/Rust 的工具进程会留着。
	// **必须用 cmd.Wait() 而非 cmd.Process.Wait()**：直接等 Process 会与 os/exec
	// 的内部记账相冲突，成功退出也会被读成 -1（preview 分支实测：go test 全 ok
	// 却报「退出码 -1」）。缓冲通道让超时路径里 goroutine 也能退出、不泄漏。
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	select {
	case <-done:
	case <-time.After(900 * time.Second):
		_ = procKill(cmd)
		guard.Close()
		fmt.Println("  ✗ 构建超时（>900s）")
		return false
	}
	guard.Close()

	code := cmd.ProcessState.ExitCode()
	ok := code == 0
	if ok {
		fmt.Printf("  ✓ 构建通过（退出码 %d）\n", code)
	} else {
		fmt.Printf("  ✗ 构建失败（退出码 %d）——详见 %s\n", code, logPath)
		// **可观测（L3）**：构建日志尾部见 OOM 特征时明说「疑似被内存上限终止」，
		// 不让使用者对着编译器堆栈猜。
		if b, rerr := os.ReadFile(logPath); rerr == nil {
			tail := b
			if len(tail) > 4096 {
				tail = tail[len(tail)-4096:]
			}
			if proc.KilledByLimit(code, string(tail)) {
				fmt.Printf("    → 日志尾部见 OOM 特征，疑似触发内存护栏（上限 %dMB，可用 HERMITSIM_MEM_LIMIT_MB 调整）\n", proc.MemoryLimitMB())
			}
		}
	}
	return ok
}

func usage() {
	fmt.Println("用法: hutil check-lang [go|rust|openresty...] [--dry-run] [--anchor]")
	fmt.Println()
	fmt.Println("  (无参数)      全部三条")
	fmt.Println("  --dry-run     只打印要做什么")
	fmt.Println("  --anchor      把契约锚与**活的** Java 服务化层比对")
	fmt.Println()
	fmt.Println("退出码: 0=通过 / 1=有失败 / 3=本分支不适用（三条语言实现不在 main 上）")
	fmt.Println("  （3 不是错误：它们在 preview/multi-lang 分支，check_all 据此判 SKIP）")
}
