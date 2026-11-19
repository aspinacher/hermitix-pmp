// Command run 是 `hutil run <mode>`：起一个挡板进程（前台/后台）。
//
// 从 `tools/run.py` 迁来。它和 e2e_smoke 的起进程**刻意分开**：那边是
// "起完、断言、杀掉"的一次性探针；这边是**用户要长期盯着的前台服务**，
// Ctrl-C 必须能两级收尾（钩子最坏拖 30s，见 internal/proc 的说明）。
//
// 保留一个实测确立的安全属性：**启动前预检监控端口 19999**。
// 为什么不预检业务端口：业务端口来源太散——TCP 由交易组的 port 决定、
// WAR 按 basePort 递增分配，抄成端口表必然腐烂；而监控端口 bind 失败时
// Java 侧只打一行 ERROR 不退出，服务看着活着却拿到旧进程的指标。
package run

import (
	"fmt"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"hermitix/hutil/internal/mvn"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/ports"
	"hermitix/hutil/internal/proc"
)

// metricsPort 监控端口。**定值**：application.yaml 的 hermitix.metrics.port
// 是字面量、不是占位符，故无需求 ConfigLoader 解析。
const metricsPort = 19999

// opts 解析后的参数。
type opts struct {
	mode       string
	background bool
	logFile    string
	extra      []string
}

// parseArgs 解析命令行。
//
// 返回 (nil, 非 0) 表示拒绝：调用方直接 return 那个码，**不进入起进程路径**。
// 抽成纯函数是为了能对"拒绝路径"做单测——真起 java 的测试又慢又不可重复，
// 而参数拒绝恰是不能出错的那一段（漏一个模式名就让挡板用错配置起来）。
//
// **第一个裸参数必须是六模式之一**（照 Python 版 argparse `choices=RUN_MODES`：
// 给了不在表里的名字就是非法选择，exit 2）。这里**不用"是模式才收、否则当额外
// 参数"那种宽松写法**——实测它会让 `run bogus` 落到「缺少模式名」路径，
// 报错信息指错方向（用户明明给了名字），且 Run 里那句 `Invalid mode` 成了死代码。
func parseArgs(args []string) (*opts, int) {
	o := &opts{}
	seenBare := false
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "-b" || a == "--background":
			o.background = true
		case a == "-l" || a == "--log":
			if i+1 >= len(args) {
				fmt.Fprintln(os.Stderr, "错误：--log 后要跟日志文件路径")
				return nil, 2
			}
			o.logFile = args[i+1]
			i++
		case a == "-h" || a == "--help":
			usage()
			return nil, 0
		case strings.HasPrefix(a, "--log="):
			o.logFile = strings.TrimPrefix(a, "--log=")
		case strings.HasPrefix(a, "--background="):
			o.background = a == "--background=true"
		case strings.HasPrefix(a, "-"):
			fmt.Fprintf(os.Stderr, "未知选项: %s\n\n", a)
			usage()
			return nil, 2
		default:
			if !seenBare {
				// **第一个**裸参数就是模式名：不在六模式表里当场拒。
				if !isMode(a) {
					fmt.Fprintf(os.Stderr, "Invalid mode: %s. Must be one of %s\n\n", a, paths.RUN_MODES)
					usage()
					return nil, 2
				}
				o.mode = a
				seenBare = true
			} else {
				o.extra = append(o.extra, a)
			}
		}
	}

	if o.mode == "" {
		usage()
		return nil, 2
	}
	return o, 0
}

// Run 入口。
func Run(args []string) int {
	o, code := parseArgs(args)
	if o == nil {
		return code
	}

	// 模式名合法性已在 parseArgs 里按 argparse choices 语义校验过，这里不再重复。

	if !fileExists(paths.FatJarPath()) {
		fmt.Fprintf(os.Stderr, "JAR not found: %s\n", paths.FatJarPath())
		fmt.Fprintln(os.Stderr, "Please run: hutil build package")
		return 1
	}

	// 监控端口预检：拦住「bind 失败不报错、服务带病运行」这一类静默故障。
	if !checkMetricsPortFree() {
		return 2
	}

	return launch(o.mode, o.extra, o.background, o.logFile)
}

// checkMetricsPortFree 确认监控端口没被占；占用则说清是谁、并给处置建议。
//
// 不改 Java 侧的失败语义（bind 失败即退出启动）：那会改变六模式共用的启动契约，
// 风险高于收益。这里的预检用零风险的方式解决同一个痛点。
func checkMetricsPortFree() bool {
	if !ports.InUse(metricsPort) {
		return true
	}
	fmt.Fprintf(os.Stderr, "[错误] 监控端口 %d 已被占用（%s）。\n", metricsPort, ports.Describe(metricsPort))
	fmt.Fprintln(os.Stderr, "       上一个挡板进程可能没退干净：硬起会导致监控端点绑到旧进程，")
	fmt.Fprintln(os.Stderr, "       读到的 /metrics 是旧进程的数据。请先结束该进程再启动：")
	fmt.Fprintln(os.Stderr, "       taskkill /PID <PID> /T /F")
	return false
}

// isMode 是否六模式之一（薄封装 paths.IsRunMode，测试里有语义名）。
func isMode(m string) bool { return paths.IsRunMode(m) }

// javaArgs 组装 java 命令行。
//
// **-D 必须在 -jar 之前**：JVM 只认启动参数期间的 -D，放在 -jar 之后会被
// 当成应用的 main 参数、静默忽略（restart_check 实测栽过——env 里的那套
// 完全没生效，容器还按 yaml 的旧端口起）。
func javaArgs(mode string, extra []string) []string {
	args := []string{
		"-Dhermitix.log.mode=" + mode, // logback [MODE] 列
		"-jar", paths.FatJarPath(),
		"--mode=" + mode,
	}
	return append(args, extra...)
}

// defaultLogPath 后台运行的缺省日志位置。
//
// 落 logs/ 而不是仓库根：根目录不随意新增文件是硬规则，且日志成堆在根目录
// 会污染 git status（logs/ 已 gitignore）。
func defaultLogPath(mode string) string {
	return filepath.Join(paths.LogsDir, mode+".log")
}

// launch 起进程：后台则马上返回、前台则等结束（Ctrl-C 两级收尾）。
func launch(mode string, extra []string, background bool, logFile string) int {
	cmdArgs := javaArgs(mode, extra)

	cmd := exec.Command(mvn.JavaBinPath(), cmdArgs...)
	cmd.Dir = paths.Root // 运行期 CWD 必须是仓库根（scripts/ 按 CWD 相对解析）
	cmd.Env = append(os.Environ(),
		"HERMITIX_MODE="+mode, // main() 前的早期日志也能带标识
		"PYTHONIOENCODING=utf-8",
	)
	if home := mvn.JavaHome(); home != "" {
		cmd.Env = append(cmd.Env, "JAVA_HOME="+home)
	}
	// 前台服务可能再拉起子进程（Groovy 脚本里的 ProcessBuilder），故自成进程组：
	// 收尾时 internal/proc 按 pgid 发组信号，能把 java 及其子进程一并带走
	// （只杀 java 会漏子进程、端口不释放）。**必须在 Start 之前设**。
	setOwnProcessGroup(cmd)

	fmt.Printf("=== Starting %s ===\n", mode)
	fmt.Printf("Command: %s\n\n", proc.QuoteForLog(append([]string{filepath.Base(cmd.Path)}, cmdArgs...)))

	if background {
		if logFile == "" {
			logFile = defaultLogPath(mode)
		}
		if err := os.MkdirAll(filepath.Dir(logFile), 0o755); err != nil {
			fmt.Fprintf(os.Stderr, "[ERROR] 建日志目录失败: %v\n", err)
			return 1
		}
		log, err := os.Create(logFile)
		if err != nil {
			fmt.Fprintf(os.Stderr, "[ERROR] 打开日志文件失败: %v\n", err)
			return 1
		}
		cmd.Stdout = log
		cmd.Stderr = log
		if err := cmd.Start(); err != nil {
			_ = log.Close()
			fmt.Fprintf(os.Stderr, "[ERROR] %v\n", err)
			return 1
		}
		_ = log.Close()
		fmt.Printf("Started in background (PID: %d), log: %s\n", cmd.Process.Pid, logFile)
		return 0
	}

	// 前台：输出直连终端，Ctrl-C 走两级收尾。
	cmd.Stdin = os.Stdin
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Start(); err != nil {
		fmt.Fprintf(os.Stderr, "[ERROR] %v\n", err)
		return 1
	}

	// **资源护栏（L3，仅前台）**：挡板进程树挂 Job（内存上限 + KILL_ON_JOB_CLOSE）——
	// hutil 意外被杀时整棵树被系统收走，不留孤儿 java。后台模式**故意不挂**：
	// 「-b」的语义就是脱离本进程存活，挂了 Job 会在 hutil 退出时把服务一起带走。
	guard := proc.Attach(cmd, mode)

	// **Wait 与信号处理分开**：Wait 在独立 goroutine 里等，主流程守着信号。
	// 若直接 cmd.Wait()，Go 的信号虽仍是异步投递，但主流程被阻塞在 Wait 里
	// 读不到「用户按了 Ctrl-C」这一事件的时机点，收尾代码只能写在共享标志位上。
	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, os.Interrupt, syscall.SIGTERM)
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()

	select {
	case <-done:
		guard.Close()
		if cmd.ProcessState != nil {
			return cmd.ProcessState.ExitCode()
		}
		return 0
	case <-sigCh:
		fmt.Println("\n收到中断，正在停止服务...")
		_ = proc.Stop(cmd, 10*time.Second, mode)
		guard.Close()
		return 130
	}
}

func usage() {
	fmt.Println("用法: hutil run <mode> [额外参数...] [选项]")
	fmt.Println()
	fmt.Println("mode: " + strings.Join(paths.RUN_MODES, " | "))
	fmt.Println()
	fmt.Println("选项:")
	fmt.Println("  -b, --background        后台运行（不占用当前终端）")
	fmt.Println("  -l, --log <文件>        后台运行的日志文件（缺省 logs/<mode>.log）")
	fmt.Println()
	fmt.Println("额外参数原样透传给挡板进程（如 --port=8081）。")
	fmt.Println()
	fmt.Println("示例:")
	fmt.Println("  hutil run httpServer")
	fmt.Println("  hutil run tcpServer -b -l .tmp/tcp.log")
}
