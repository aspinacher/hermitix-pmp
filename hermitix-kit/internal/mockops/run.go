package mockops

import (
	"fmt"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"hermitix-kit/internal/ports"
	"hermitix-kit/internal/proc"
)

// RunOpts hx mock run 的选项(蓝本 hutil run 的参数面 + kit 的 --dry-run)。
type RunOpts struct {
	Background bool   // -b:后台运行(不占当前终端;脱离本进程存活,不挂 Job 护栏)
	LogFile    string // -l:后台日志文件;空 = <mock>/logs/<mode>.log
	DryRun     bool   // --dry-run:只打印将执行的命令,不真起
}

// Run 起一个挡板进程(前台/后台)。语义对齐蓝本 hutil run:
//
//  1. 启动前预检监控端口:监控端口 bind 失败时 Java 侧只打一行 ERROR 不退出,
//     服务看着活着却拿到旧进程的指标——必须拦(蓝本实测的安全属性)。
//     不预检业务端口:业务端口来源太散(TCP 由交易组 port 决定、WAR 按 basePort
//     递增),抄成端口表必然腐烂。
//  2. 前台:新进程组 + Job 护栏(KILL_ON_JOB_CLOSE,hx 意外退出不留孤儿 java)+
//     Ctrl-C 两级收尾(退出码 130)。
//  3. 后台:立即返回并打印 PID;刻意不挂护栏——「-b」的语义就是脱离本进程存活。
//
// 返回 (退出码, nil) 或 (约定码 0/1/2, err):
// 找不到 jar → 1(与蓝本同码);监控端口被占 → 2;模式非法 → 2。
func (e *Env) Run(mode string, extra []string, o RunOpts) (int, error) {
	if !e.IsMode(mode) {
		return 2, fmt.Errorf("非法模式 %q;可用:%s(模式清单来自 config/projects.yml 的 params.runModes)", mode, strings.Join(e.Modes, " | "))
	}
	if o.DryRun {
		argv := append([]string{e.JavaBin}, e.javaArgs(mode, extra)...)
		fmt.Printf("[dry-run] 工作目录 %s\n", filepath.ToSlash(e.Root))
		fmt.Printf("[dry-run] 命令:%s\n", strings.Join(argv, " "))
		fmt.Println("dry-run 结束:未启动任何进程。")
		return 0, nil
	}
	if !fileExists(e.FatJar) {
		return 1, fmt.Errorf("找不到 fat jar: %s\n请先:hx mock build clean 再 hx mock build package", filepath.ToSlash(e.FatJar))
	}
	if holders := ports.Holders(e.MetricsPort); len(holders) > 0 {
		return 2, fmt.Errorf("监控端口 %d 已被占用(%s)。上一个挡板进程可能没退干净:硬起会导致监控端点绑到旧进程,读到的 /metrics 是旧进程的数据。请先结束该进程(taskkill /PID <PID> /T /F)再启动", e.MetricsPort, ports.Describe(e.MetricsPort))
	}
	return e.launch(mode, extra, o)
}

// launch 起进程:后台马上返回、前台等结束(Ctrl-C 两级收尾)——蓝本 hutil run.launch 同款。
func (e *Env) launch(mode string, extra []string, o RunOpts) (int, error) {
	cmdArgs := e.javaArgs(mode, extra)
	cmd := exec.Command(e.JavaBin, cmdArgs...)
	cmd.Dir = e.Root // 运行期 CWD 必须是仓库根(scripts/ 按 CWD 相对解析)
	cmd.Env = e.childEnv(mode)
	// 前台服务可能再拉起子进程(Groovy 脚本里的 ProcessBuilder),故自成进程组:
	// 收尾时按组收尾,能把 java 及其子进程一并带走。必须在 Start 之前设。
	proc.SetOwnProcessGroup(cmd)

	fmt.Printf("=== Starting %s ===\n", mode)
	fmt.Printf("Command: %s %s\n\n", filepath.Base(e.JavaBin), strings.Join(cmdArgs, " "))

	if o.Background {
		logFile := o.LogFile
		if logFile == "" {
			logFile = filepath.Join(e.Root, "logs", mode+".log") // 落 logs/ 不污染仓库根(蓝本同款)
		}
		if err := os.MkdirAll(filepath.Dir(logFile), 0o755); err != nil {
			return 1, fmt.Errorf("建日志目录失败: %w", err)
		}
		log, err := os.Create(logFile)
		if err != nil {
			return 1, fmt.Errorf("打开日志文件失败: %w", err)
		}
		defer log.Close()
		cmd.Stdout = log
		cmd.Stderr = log
		if err := cmd.Start(); err != nil {
			return 1, fmt.Errorf("启动失败: %w", err)
		}
		fmt.Printf("Started in background (PID: %d), log: %s\n", cmd.Process.Pid, filepath.ToSlash(logFile))
		return 0, nil
	}

	// 前台:输出直连终端,Ctrl-C 走两级收尾。
	cmd.Stdin = os.Stdin
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Start(); err != nil {
		return 1, fmt.Errorf("启动失败: %w", err)
	}
	// 资源护栏(L3,仅前台):挡板进程树挂 Job(KILL_ON_JOB_CLOSE)——
	// hx 意外被杀时整棵树被系统收走,不留孤儿 java。
	guard := proc.Attach(cmd, mode)

	// Wait 与信号处理分开:Wait 在独立 goroutine 里等,主流程守着信号
	//(蓝本实测:直接 Wait 会错过 Ctrl-C 的处理时机点)。
	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, os.Interrupt, syscall.SIGTERM)
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()

	select {
	case <-done:
		guard.Close()
		if cmd.ProcessState != nil {
			return cmd.ProcessState.ExitCode(), nil
		}
		return 0, nil
	case <-sigCh:
		fmt.Println("\n收到中断,正在停止服务...")
		_ = proc.Stop(cmd, 10*time.Second, mode)
		guard.Close()
		return 130, nil
	}
}
