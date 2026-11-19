package restartcheck

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"hermitix/hutil/internal/ports"
	"hermitix/hutil/internal/proc"
)

// check 一项判据。
type check struct {
	name   string
	ok     bool
	detail string
}

// Run 入口。
func Run(_ []string) int {
	if !fileExists(fatJar()) {
		fmt.Println("找不到 fat jar——先 hutil build clean 再 hutil build package")
		return 1
	}
	if !fileExists(filepath.Join(javaHome(), "bin", "javac.exe")) &&
		!fileExists(filepath.Join(javaHome(), "bin", "javac")) {
		fmt.Printf("找不到 javac: %s\n", javaHome())
		return 1
	}

	// **先查端口**：占着就退出，别在错的进程上验一轮。
	// （Python 版同此；这是"端口被占 → 断言打到旧进程 → 假通过"的前置拦阻。）
	busy := []int{}
	for _, p := range []int{stubPort, metricsPort} {
		if ports.InUse(p) {
			busy = append(busy, p)
		}
	}
	if len(busy) > 0 {
		fmt.Printf("端口 %v 被占用（残留挡板？）——先清掉再跑\n", busy)
		fmt.Println("  查占用后结束它: taskkill /PID <pid> /F")
		return 1
	}

	if err := os.MkdirAll(extDir(), 0o755); err != nil {
		fmt.Println("建 extensions 目录失败:", err)
		return 1
	}
	if err := os.MkdirAll(tmpDir(), 0o755); err != nil {
		fmt.Println("建 .tmp 目录失败:", err)
		return 1
	}

	var checks []check
	stub := startStub()
	if stub == nil {
		return 1
	}
	defer stopStub(stub)

	fmt.Println("== 建 V1 jar + 起挡板 ==")
	if err := buildJar(filepath.Join(workDir(), "src"), javaV1, jarPath()); err != nil {
		fmt.Println("  建 V1 jar 失败:", err)
		return 1
	}

	if !waitPort(stubPort, 40*time.Second) {
		fmt.Println("  挡板端口未监听")
		return 1
	}
	if !waitLog("热加载已启动", 25*time.Second) {
		fmt.Println("  未见『热加载已启动』")
		return 1
	}
	// 等扩展真的装载（/__api 里出现 rt.Tools）——不靠 sleep 赌
	v1Ready := false
	for i := 0; i < 40; i++ {
		if strings.HasPrefix(callOnce(0).kind, "ok:V1") {
			v1Ready = true
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	checks = append(checks, check{"V1 就绪", v1Ready, ""})
	if !v1Ready {
		return report(checks)
	}

	fmt.Printf("== 持续调用，中途替换 jar（热扫间隔 %ds） ==\n", scanInterval)
	var records []outcome
	for i := 0; i < rounds; i++ {
		if i == rounds/2 {
			fmt.Println("  [替换 jar → V2]")
			if err := buildJar(filepath.Join(workDir(), "src"), javaV2, jarPath()); err != nil {
				fmt.Println("  建 V2 jar 失败:", err)
				return report(append(checks, check{"替换 jar → V2", false, err.Error()}))
			}
		}
		rec := callOnce(i)
		records = append(records, rec)
		fmt.Printf("  #%02d %-28s %s\n", i, rec.kind, rec.detail)
		time.Sleep(400 * time.Millisecond)
	}

	// 等自愈：替换后应出现 V2
	healed := false
	for i := 0; i < 40; i++ {
		if callOnce(999).kind == "ok:V2-REPLACED" {
			healed = true
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	checks = append(checks, check{"替换后自愈（出现 V2）", healed, ""})

	// 判据一：无悬挂（transport 类 = 超时/连接异常）
	var hangs []string
	for _, r := range records {
		if strings.HasPrefix(r.kind, "transport:") {
			hangs = append(hangs, r.kind)
		}
	}
	checks = append(checks, check{"全程无悬挂/连接异常", len(hangs) == 0, join(hangs)})

	// 判据二：失败必须有明确错误码（http 状态），不能是空响应/连接重置
	var vagues []string
	for _, r := range records {
		if !r.ok && !strings.HasPrefix(r.kind, "http") {
			vagues = append(vagues, r.kind)
		}
	}
	checks = append(checks, check{"失败均有明确错误码", len(vagues) == 0, join(vagues)})

	// 判据三：成功率要有意义（替换是瞬间动作，绝大多数调用应成功）
	okc := 0
	for _, r := range records {
		if r.ok {
			okc++
		}
	}
	checks = append(checks, check{
		fmt.Sprintf("成功率 %d/%d", okc, len(records)),
		okc >= len(records)-2,
		"允许替换瞬间至多 2 次失败",
	})

	return report(checks)
}

// startStub 起真挡板（扩展开关经环境变量打开，与 Python 版一致）。
func startStub() *exec.Cmd {
	log, err := os.Create(stubLog())
	if err != nil {
		fmt.Println("建日志失败:", err)
		return nil
	}
	cmd := exec.Command(javaBin(), javaArgs(stubPort, metricsPort, scanInterval)...)
	cmd.Dir = root()
	// **必须重定向到日志文件**：不设 Stdout/Stderr 时子进程继承父进程的
	// （Go 默认 nil = 接到 /dev/null），于是 waitLog 永远等不到 marker，
	// 而 waitPort 可能已通——症状是"挡板起来了但没有日志"，极难定位。
	// （重构 javaArgs 时把这行弄丢过，实测踩过：日志 0 字节。）
	cmd.Stdout = log
	cmd.Stderr = log
	// extensionsEnabled 在 yaml 里是 `${HERMITIX_EXT_ENABLED:false}` 占位符，
	// 故这个环境变量**真的生效**（与 scan 间隔不同——那个键是字面量，见 javaArgs）。
	cmd.Env = append(os.Environ(), "HERMITIX_EXT_ENABLED=true")
	if err := cmd.Start(); err != nil {
		_ = log.Close()
		fmt.Println("  启动挡板失败:", err)
		return nil
	}
	return cmd
}

func itoa(n int) string { return strconv.Itoa(n) }

// javaArgs 构造 JVM + 应用参数。**抽成函数是为了可测**——顺序错了是静默失败
// （挡板照 yaml 绑端口、bind 失败只打 ERROR 不退出，而 waitPort 等另一个口），
// 运行期看不出来，只能靠测试钉住。
func javaArgs(stubPort, metricsPort, extScan int) []string {
	return []string{
		// -D 是 JVM 参数，必须在 -jar 之前
		"-Dhermitix.httpServer.port=" + itoa(stubPort),
		"-Dhermitix.metrics.port=" + itoa(metricsPort),
		// **必须用 -D 设这个键**：yaml 里 extensionsScanIntervalSeconds 是**字面量 5**，
		// 不是 ${HERMITIX_HTTP_EXT_SCAN:n} 占位符 ⇒ 只设环境变量毫无作用。
		// （Python 版也设了这个 env 变量，那是**空操作**——照搬时一并修正。）
		"-Dhermitix.httpServer.extensionsScanIntervalSeconds=" + itoa(extScan),
		"-jar", fatJar(), "--mode=httpServer",
	}
}

func stopStub(cmd *exec.Cmd) {
	// 两级收尾：与 e2e_smoke 同口径（钩子最坏被拖住 ~30s）。
	_ = proc.Stop(cmd, 10*time.Second, "restart-stub")
	// 清理运行期产物：扩展 jar 是我们造的，别留在 scripts/ 里
	_ = os.Remove(jarPath())
}

func report(checks []check) int {
	fmt.Println()
	ok := 0
	for _, c := range checks {
		mark := "✗"
		if c.ok {
			mark = "✓"
		}
		line := fmt.Sprintf("  %s %s", mark, c.name)
		if c.detail != "" {
			line += "  [" + c.detail + "]"
		}
		if len(line) > 240 {
			line = line[:240] + "…"
		}
		fmt.Println(line)
		if c.ok {
			ok++
		}
	}
	fmt.Printf("\n汇总: %d/%d 通过\n", ok, len(checks))
	if ok == len(checks) {
		return 0
	}
	return 1
}

func join(list []string) string {
	if len(list) == 0 {
		return "无"
	}
	out := ""
	for i, s := range list {
		if i > 0 {
			out += "; "
		}
		out += s
	}
	return out
}

func waitPort(port int, timeout time.Duration) bool {
	return ports.WaitPort(port, timeout, "127.0.0.1", 250*time.Millisecond, 500*time.Millisecond)
}

func waitLog(marker string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if b, err := os.ReadFile(stubLog()); err == nil {
			if strings.Contains(string(b), marker) {
				return true
			}
		}
		time.Sleep(300 * time.Millisecond)
	}
	return false
}
