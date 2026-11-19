package mockops

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"hermitix-kit/internal/ports"
	"hermitix-kit/internal/proc"
)

// 端到端冒烟(蓝本 hutil cmd/e2esmoke 的忠实移植):
// 真起进程(fat jar)验证各协议挡板运行时「装配链」整体可用——
// HermitixApplication → Starter → Bootstrap → Handler → 脚本引擎。
// 与单测/集成测试(EmbeddedChannel 或进程内起端口)互补:这里走真实可执行产物 +
// 真实 --mode 入口,覆盖各 Starter/入口这些「单测不好覆盖的装配胶水」。
//
// 蓝本三条必须保留的设计(都来自实测教训):
//  1. start 里就拦端口占用:端口被占时旧进程仍在服务——waitPort 会立刻返回 true,
//     随后断言读到的全是旧进程的响应,于是测试"通过"、验的却不是本次 jar。
//     这类假阳性比启动失败更难查。宁可早失败,不要拿别人的服务骗自己。
//  2. 起不来记一项 FAIL 并返回(不 panic/不中断):调用方顺序跑各 check,
//     一个模式起不来不该中断整个流程——记 FAIL 才能继续跑完、报告仍完整。
//  3. 等日志而非等端口:首次扫描注册路由在另一线程,端口先通、路由后注册
//    (实测窗口数百毫秒)——直接发请求会撞「路由未就绪」的启动竞态。

// 端口常量(与蓝本一致;注释说明其来源,便于将来核对)。
const (
	httpPort    = 11000 // hermitix.httpServer.port
	mqPort      = 16161 // hermitix.mqServer.port(避开 Windows 动态端口区间)
	tcpEchoPort = 10002 // scripts/tcpServer/echo(fixed-header)
	warPort     = 18000 // warServer basePort 递增的起点
	proxyPort   = 11100 // hermitix.proxyServer.port
	upstream1   = 11101 // 本地假上游(仅冒烟用)
	upstream2   = 11102 // 第二个假上游:验证拦截脚本分流
	filePort    = 12000 // hermitix.fileServer.port(HTTP 文件端点)
	mqttPort    = 1883  // hermitix.mqttServer.port(MQTT 标准端口)
)

// timeout 各等待环节的超时(按蓝本实测值,别凭感觉改)。
const (
	waitPortDefault = 25 * time.Second
	waitPortLong    = 40 * time.Second // WAR 部署慢(内嵌 Tomcat)
	waitPortTCP     = 30 * time.Second // TCP 蓝本给 30s
	waitLogDefault  = 15 * time.Second
	waitLogJob      = 6 * time.Second // JOB 标志正常 ~1.1s 出现;给 6s 够且失败路径不白等 15s
)

// result 一项检查。
type result struct {
	name string
	ok   bool
	info string
}

// runner 一个正在跑的挡板进程。
type runner struct {
	mode  string
	cmd   *exec.Cmd
	guard *proc.Guard // 资源护栏(Windows Job Object);Close 必须在进程退出之后
}

// E2E 冒烟状态机:累积 results,顺序执行各 check。
type E2E struct {
	env     *Env
	results []result
}

// SmokeError 冒烟有失败项(cmdutil 据此给退出码 1)。
type SmokeError struct {
	Passed int
	Total  int
}

func (e *SmokeError) Error() string {
	return fmt.Sprintf("冒烟 %d/%d 通过,有 %d 项失败(明细见上方;各模式日志在 mock 仓 .tmp/e2e-<mode>.log)", e.Passed, e.Total, e.Total-e.Passed)
}

// E2ESmoke 入口:顺序跑八项,每项起真进程、验完就停。
// 前置:先 hx mock build clean 再 hx mock build package 打 fat jar(蓝本契约:
// 冒烟不自行打包,缺 jar 直接退出——mock 仓 docs/开发手册/testing.md 同款语义)。
func (e *Env) E2ESmoke() error {
	// 并发闸(L4):冒烟要起八个真进程——与任何构建/打包并发会互相撕。
	release, err := proc.AcquireGate(filepath.Join(e.KitRoot, ".tmp"), "hx mock e2e-smoke")
	if err != nil {
		return err
	}
	defer release()

	if !fileExists(e.FatJar) {
		return fmt.Errorf("未找到 fat jar: %s\n请先:hx mock build clean 再 hx mock build package", filepath.ToSlash(e.FatJar))
	}
	x := &E2E{env: e}
	fmt.Println("== 端到端冒烟(真实进程)==")

	x.checkHTTP()
	x.checkMQ()
	x.checkTCP()
	x.checkJOB()
	x.checkWAR()
	x.checkPROXY()
	x.checkFILE()
	x.checkMQTT()

	for _, r := range x.results {
		mark := "PASS"
		if !r.ok {
			mark = "FAIL"
		}
		info := r.info
		if len(info) > 90 {
			info = info[:90] + "…"
		}
		fmt.Printf("  %s  %s  | %s\n", mark, r.name, info)
	}

	passed := 0
	for _, r := range x.results {
		if r.ok {
			passed++
		}
	}
	fmt.Printf("\n冒烟:%d/%d 通过\n", passed, len(x.results))

	if passed != len(x.results) {
		fmt.Fprintln(os.Stderr, "\n有失败项。常见成因:")
		fmt.Fprintln(os.Stderr, "  1. 端口被别的进程占着(先看各项的『已被占用』提示)——")
		fmt.Fprintln(os.Stderr, "     占着会让断言打到旧进程上,报错具有误导性;")
		fmt.Fprintln(os.Stderr, "  2. fat jar 不是本次打的:跑 hx mock build clean 再 hx mock build package;")
		fmt.Fprintln(os.Stderr, "  3. 具体日志见 mock 仓 .tmp/e2e-<mode>.log。")
		return &SmokeError{Passed: passed, Total: len(x.results)}
	}
	fmt.Println("全部冒烟检查通过(基线 40 项,与蓝本 hutil e2e-smoke 一致)。")
	return nil
}

// start 起真实进程;若目标端口已被别的进程占着,记为一项 FAIL 并返回 nil。
// jvmArgs:给 java 的额外 -D 开关(如 fileServer 冒烟把 hermitix.fileRoot 指到临时目录,零污染)。
func (x *E2E) start(mode string, port int, jvmArgs ...string) *runner {
	if port != 0 {
		if holders := ports.Holders(port); len(holders) > 0 {
			// 说清这是「监控端口」还是该模式的业务端口:job/war 这类没有专属业务
			// 端口的模式预检的正是监控端口——措辞含混会让人误以为 job 有端口要求。
			kind := fmt.Sprintf("端口 %d", port)
			if port == x.env.MetricsPort {
				kind = fmt.Sprintf("监控端口 %d", x.env.MetricsPort)
			}
			who := "PID " + strings.Join(holders, "、PID ")
			x.results = append(x.results, result{
				name: mode + " 启动",
				ok:   false,
				info: fmt.Sprintf("%s已被占用(%s)——先结束该进程,否则验的是旧进程的服务", kind, who),
			})
			return nil
		}
	}

	if err := os.MkdirAll(x.env.tmpDir(), 0o755); err != nil {
		x.results = append(x.results, result{mode + " 启动", false, "建 .tmp 目录失败: " + err.Error()})
		return nil
	}
	log, err := os.Create(x.env.e2eLogPath(mode))
	if err != nil {
		x.results = append(x.results, result{mode + " 启动", false, "建日志文件失败: " + err.Error()})
		return nil
	}

	args := []string{"-Dhermitix.log.mode=" + mode} // logback [MODE] 列
	args = append(args, jvmArgs...)
	args = append(args, "-jar", x.env.FatJar, "--mode="+mode)
	cmd := exec.Command(x.env.JavaBin, args...)
	cmd.Dir = x.env.Root // 运行期 CWD 必须是仓库根(scripts/ 按 CWD 相对解析)
	cmd.Stdout = log
	cmd.Stderr = log
	cmd.Env = x.env.childEnv(mode)

	if err := cmd.Start(); err != nil {
		_ = log.Close()
		x.results = append(x.results, result{mode + " 启动", false, "启动失败: " + err.Error()})
		return nil
	}
	// 资源护栏(L3):挡板进程树挂 Job(KILL_ON_JOB_CLOSE)——
	// 本进程若意外退出,整棵树被系统收走,不留占着端口的孤儿 java。
	return &runner{mode: mode, cmd: cmd, guard: proc.Attach(cmd, mode)}
}

// stop 停止真实进程。两级收尾(terminate → 超时再 kill)。
// 为什么必须两级:Java 侧 ShutdownHook 链最长等满 30s,死循环脚本占住的线程
// Java 无法强杀 → 钩子可能被拖住近 30s;本函数又在 defer(= Go 的 finally)里被调,
// 超时必须升级强杀而不是把错误盖掉真正的检查结果。
func (r *runner) stop() {
	if r == nil || r.cmd == nil {
		return
	}
	// grace 10s:多数情况即时退出,最坏也只需再等 10s(要小于钩子最坏 30s)。
	_ = proc.Stop(r.cmd, 10*time.Second, r.mode)
	r.guard.Close() // 在进程退出之后——KILL_ON_JOB_CLOSE 会杀掉还活着的树
}

// waitPort 等端口可连接。阈值由调用方给,不设全局默认(蓝本纪律)。
func waitPort(port int, timeout time.Duration) bool {
	return ports.WaitPort(port, timeout, "127.0.0.1", 200*time.Millisecond, 500*time.Millisecond)
}

// waitLog 等日志出现 marker = 服务就绪(而非仅端口监听)。
// 判据:日志含 marker(如「热加载已启动」= 首次扫描完成、路由已注册)。
func (x *E2E) waitLog(mode, marker string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if b, err := os.ReadFile(x.env.e2eLogPath(mode)); err == nil && strings.Contains(string(b), marker) {
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

// readLog 读某模式的完整日志(断言 [MODE] 列等用)。
func (x *E2E) readLog(mode string) string {
	b, err := os.ReadFile(x.env.e2eLogPath(mode))
	if err != nil {
		return ""
	}
	return string(b)
}

// detail 截断 info 供单行展示(日志内容可能很长)。
func detail(s string, n int) string {
	s = strings.ReplaceAll(s, "\n", " ")
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}
