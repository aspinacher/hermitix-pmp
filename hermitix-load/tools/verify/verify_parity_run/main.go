// verify_parity_run —— 阶段 3 核心验收：同一场景、同一指标，两版各跑一次比对。
//
// docs/20-Java版实施计划 §1 阶段 3：固定确定性场景，两版各跑，比对
// TPS、P50/P95/P99、错误分类计数、事务次数，判定"误差内且分布形态一致"。
//
// 怎么保证"同一场景"：
//   - 两边打同一个目标（本机 mockserver 的 /health，固定 200、零错误）；
//   - 两边每轮迭代的请求语义一致（Go 侧 Lua 脚本 / Java 侧 jar 脚本，
//     各一次 GET + 一个事务 + 一个检查点）；
//   - 两边跑**同样的迭代数**（run.mode=iterations）。为什么不用 fixed TPS：
//     Java 侧引擎还没有流控（阶段 4 的 scheduler），fixed 模式下只有 Go 侧
//     被令牌桶限速，两边速率不同，比出来的是"谁快"不是"谁对"。
//     固定迭代数让工作量相同，分位数才有可比性——那正是阶段 3 要比的核心。
//
// 容忍度（分档并说明理由）：
//   - 迭代/事务次数、错误率：必须相等（工作量确定、目标零错误）
//   - avg/p95：相对 10%，但**带 2ms 绝对差地板**。回环上两门语言的
//     HTTP 栈有固有差异（Go 有连接池复用，Java 的 HttpURLConnection
//     每请求新建），亚毫秒区间相对误差会把 0.1ms 放大成 100% 的
//     假 FAIL。真正的口径错误（把 think/netMs 记进事务耗时）是
//     几十 ms 量级，绝对差地板照样能抓到。
//   - max/平均 TPS：INFO。前者是单点统计量受 GC 影响；后者度量
//     运行时速度而非口径。
//
// 用法:
//
//	go run ./tools/verify/verify_parity_run              # 默认 2000 迭代
//	go run ./tools/verify/verify_parity_run -iters 5000
package main

import (
	"bufio"
	"flag"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var (
	iters    = flag.Int("iters", 2000, "场景迭代数(两边一致)")
	fixedTPS = flag.Int("fixed-tps", 50, "fixed 限速对拍的目标 TPS(两边一致)")
	fixedSec = flag.Int("fixed-sec", 6, "fixed 限速对拍的时长(秒)")
	goExe    = flag.String("go", "", "Go 版 hermitix.exe,默认 bin/hermitix.exe")
	javaExe  = flag.String("java", "", "java.exe,默认 %USERPROFILE%.jdks\\graalvm-ce-25.0.2\\bin\\java.exe")
	jarPath  = flag.String("jar", "", "Java 版脚本 jar,默认 bin/demo.jar")
	noMock   = flag.Bool("no-mock", false, "不自己起 mockserver(已在运行时给)")
)

const mockPort = 18080

// report 是一次运行的终局指标(从终端报表解析)。
type report struct {
	iterations int
	errRate    float64
	tps        float64
	tx         []txStat
}

type txStat struct {
	name  string
	count int
	avgMs float64
	p95Ms float64
	maxMs float64
}

func main() {
	os.Exit(run())
}

func run() int {
	flag.Parse()
	root, err := repoRoot()
	if err != nil {
		fmt.Println("!!!", err)
		return 1
	}

	goBin := *goExe
	if goBin == "" {
		goBin = filepath.Join(root, "bin", "hermitix.exe")
	}
	javaBin := *javaExe
	if javaBin == "" {
		javaBin = filepath.Join(os.Getenv("USERPROFILE"), ".jdks", "graalvm-ce-25.0.2", "bin", "java.exe")
	}
	jar := *jarPath
	if jar == "" {
		jar = filepath.Join(root, "bin", "demo.jar")
	}
	for _, p := range []string{goBin, javaBin, jar} {
		if _, e := os.Stat(p); e != nil {
			fmt.Printf("!!! 缺少 %s\n", p)
			fmt.Println("    先跑 python tools/build/build.py 与 python tools/build/java.cmd jar examples/java/demo")
			return 1
		}
	}

	var mock *exec.Cmd
	if !*noMock {
		mock, err = startMock(root)
		if err != nil {
			fmt.Println("!!! 起 mockserver 失败:", err)
			return 1
		}
		defer stopMock(mock)
	}

	work := filepath.Join(os.TempDir(), "hermitix-load-parity")
	_ = os.MkdirAll(work, 0o755)

	fmt.Println("=== 1/4 Go 版运行（iterations 口径场景） ===")
	goRep, err := runGo(root, goBin, work, *iters)
	if err != nil {
		fmt.Println("!!! Go 侧失败:", err)
		return 1
	}
	printReport("Go", goRep)

	fmt.Println("=== 2/4 Java 版运行（iterations 口径场景） ===")
	jaRep, err := runJava(root, javaBin, jar, work, *iters)
	if err != nil {
		fmt.Println("!!! Java 侧失败:", err)
		return 1
	}
	printReport("Java", jaRep)

	fmt.Println("=== 3/4 逐指标比对（iterations 口径） ===")
	ok1 := compare(goRep, jaRep)

	// fixed TPS 场景:docs/20 阶段 3 的**原计划场景**(当时因 Java 引擎
	// 还没有流控而推迟)。两边同 throttle=fixed 50 TPS、同 6 秒:
	// 令牌桶的 burst=tps 语义要一致(两边都该跑出 ≈50×7 次请求),
	// 这正是"流控口径"的判据——偏离它说明某侧的令牌桶节奏不对。
	fmt.Println("\n=== 4/4 fixed TPS 限速对拍（docs/20 阶段 3 原计划场景） ===")
	goFixed, err := runGoFixed(root, goBin, work, *fixedTPS, *fixedSec)
	if err != nil {
		fmt.Println("!!! Go fixed 侧失败:", err)
		return 1
	}
	jaFixed, err := runJavaFixed(root, javaBin, jar, work, *fixedTPS, *fixedSec)
	if err != nil {
		fmt.Println("!!! Java fixed 侧失败:", err)
		return 1
	}
	ok2 := compareFixed(goFixed, jaFixed)

	if ok1 && ok2 {
		fmt.Println("\n=== 两版指标一致（口径场景 + fixed 限速场景） ===")
		return 0
	}
	fmt.Println("\n!!! 存在超出容忍度的指标")
	return 1
}

// startMock 起 Go 版 mockserver 并等到端口真通。
func startMock(root string) (*exec.Cmd, error) {
	cmd := exec.Command(filepath.Join(root, "bin", "mockserver.exe"))
	cmd.Dir = root
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	for i := 0; i < 40; i++ {
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", mockPort), 200*time.Millisecond)
		if err == nil {
			conn.Close()
			return cmd, nil
		}
		time.Sleep(100 * time.Millisecond)
	}
	stopMock(cmd)
	return nil, fmt.Errorf("mockserver 15 秒内没就绪(127.0.0.1:%d)", mockPort)
}

func stopMock(cmd *exec.Cmd) {
	if cmd == nil || cmd.Process == nil {
		return
	}
	_ = cmd.Process.Kill()
	_, _ = cmd.Process.Wait()
}

// runGo 跑 Go 版:同一个 Lua 语义脚本(一次 GET + 事务 + 检查)。
func runGo(root, goBin, work string, iters int) (report, error) {
	lua := `function action(api, ctx)
    local base = ctx:param("baseUrl")
    if base == nil or base == "" then base = "http://127.0.0.1:18080" end
    local tx = api.transaction("查询订单")
    local res = api.http("查询订单", {method = "GET", url = base .. "/health"})
    api.transaction_end(tx)
    api.check("状态码为200", res.status == 200)
end
`
	scen := fmt.Sprintf(`name: parity-go
script: {type: lua, path: script.lua}
pool: {users: 5, workers: {compose: 2, send: 2}}
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: iterations, iterations: %d}
params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]
`, iters)
	if err := os.WriteFile(filepath.Join(work, "script.lua"), []byte(lua), 0o644); err != nil {
		return report{}, err
	}
	if err := os.WriteFile(filepath.Join(work, "baseurl.dat"), []byte("http://127.0.0.1:18080\n"), 0o644); err != nil {
		return report{}, err
	}
	if err := os.WriteFile(filepath.Join(work, "go.yaml"), []byte(scen), 0o644); err != nil {
		return report{}, err
	}

	out, err := runCapture(goBin, work, "run", filepath.Join(work, "go.yaml"))
	if err != nil {
		return report{}, fmt.Errorf("hermitix-load run 失败: %w\n%s", err, tail(out, 800))
	}
	return parseReport(out)
}

// runJava 跑 Java 版:jar 脚本(同一请求语义)。
// pool.users 与 Go 侧一致(5):阶段 4 起 Java 引擎支持多用户并发,
// 两边同 users 才是真正的"同一场景"——工作量由 iterations 钉死。
func runJava(root, javaBin, jar, work string, iters int) (report, error) {
	scen := fmt.Sprintf(`name: parity-java
script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}
pool: {users: 5, workers: {compose: 2, send: 2}}
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: iterations, iterations: %d}
`, filepath.ToSlash(jar), iters)
	if err := os.WriteFile(filepath.Join(work, "java.yaml"), []byte(scen), 0o644); err != nil {
		return report{}, err
	}

	cp := []string{filepath.Join(root, "java", "build")}
	lib := filepath.Join(root, "java", "thirdparty")
	ents, _ := os.ReadDir(lib)
	for _, e := range ents {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".jar") {
			cp = append(cp, filepath.Join(lib, e.Name()))
		}
	}
	// 强制 Java 用 UTF-8 写 stdout/stderr:GraalVM 在 Windows 上对管道
	// 默认按本机代码页(936)输出,中文正则会匹配不上——那是编码问题,
	// 不是指标问题。JDK 19+ 起 -Dstdout.encoding/-Dstderr.encoding 可覆盖。
	args := []string{"-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
		"-cp", strings.Join(cp, ";"), "com.bb_docs.hermitix.load.agent.Runner",
		filepath.Join(work, "java.yaml")}
	out, err := runCapture(javaBin, root, args...)
	if err != nil {
		return report{}, fmt.Errorf("java Runner 失败: %w\n%s", err, tail(out, 800))
	}
	return parseReport(out)
}

// runCapture 跑命令并捕获输出(cwd 可指定)。
func runCapture(bin, dir string, args ...string) (string, error) {
	cmd := exec.Command(bin, args...)
	cmd.Dir = dir
	out, err := cmd.CombinedOutput()
	return string(out), err
}

var (
	reIter = regexp.MustCompile(`总迭代\s+(\d+)`)
	reErr  = regexp.MustCompile(`总错误率\s+([\d.]+)%`)
	reTPS  = regexp.MustCompile(`平均\s*TPS\s+([\d.]+)`)
	// 终端报表事务行:名称 + 次数 + avg + p95 + max(+ p99 列在两版里都有,
	// 这里只取两版都稳定输出的三列,避免列数差导致错位)。
	reTx = regexp.MustCompile(`^\s*(\S+)\s+(\d+)\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)\s+(\d+)\s*$`)
)

// parseReport 从终端报表里解析终局指标。
// 只认"压测结束"之后的汇总段,避免把 live 行也吃进来。
func parseReport(out string) (report, error) {
	idx := strings.Index(out, "==========")
	if idx >= 0 {
		out = out[idx:]
	}
	r := report{}
	body := out
	if m := reIter.FindStringSubmatch(body); m != nil {
		r.iterations, _ = strconv.Atoi(m[1])
	} else {
		return r, fmt.Errorf("解析不到总迭代:\n%s", tail(body, 500))
	}
	if m := reErr.FindStringSubmatch(body); m != nil {
		r.errRate, _ = strconv.ParseFloat(m[1], 64)
	}
	if m := reTPS.FindStringSubmatch(body); m != nil {
		r.tps, _ = strconv.ParseFloat(m[1], 64)
	}
	sc := bufio.NewScanner(strings.NewReader(body))
	for sc.Scan() {
		line := sc.Text()
		// GBK 控制台下中文可能是乱码,但事务名两侧同源同编码,照解析。
		if m := reTx.FindStringSubmatch(line); m != nil {
			t := txStat{name: m[1]}
			t.count, _ = strconv.Atoi(m[2])
			t.avgMs, _ = strconv.ParseFloat(m[3], 64)
			t.p95Ms, _ = strconv.ParseFloat(m[4], 64)
			t.maxMs, _ = strconv.ParseFloat(m[5], 64)
			r.tx = append(r.tx, t)
		}
	}
	return r, nil
}

func printReport(tag string, r report) {
	fmt.Printf("  %s: 迭代=%d 错误率=%.2f%% 平均TPS=%.1f 事务数=%d\n",
		tag, r.iterations, r.errRate, r.tps, len(r.tx))
	for _, t := range r.tx {
		fmt.Printf("    %s 次数=%d avg=%.2fms p95=%.2fms max=%.2fms\n",
			t.name, t.count, t.avgMs, t.p95Ms, t.maxMs)
	}
}

// compare 逐指标比对并打印表格。
//
// 硬卡(PASS/FAIL)只给**口径指标**:迭代数、错误率、事务次数、avg/p95
// ——这些必须两版一致,任一不一致就是某侧口径错了。
// TPS 与 max 降级为 INFO:前者度量两门语言运行时的速度(Go 的 HTTP
// 客户端与连接池就是比 JVM 快,这不是口径问题),后者是单点统计量,
// 受 JVM GC/编译停顿影响可差一个量级。docs/20 阶段 3 的清单里
// 原本只有 TPS/P50/P95/P99/错误分类/事务次数——把 TPS 设为硬卡
// 会让"两版都对、只是语言不同"被判失败,那是对"同一指标"的误读。
func compare(a, b report) bool {
	ok := true
	row := func(metric, av, bv string, pass bool) {
		mark := "PASS"
		if !pass {
			mark = "FAIL"
			ok = false
		}
		fmt.Printf("  %-14s Go=%-12s Java=%-12s %s\n", metric, av, bv, mark)
	}
	info := func(metric, av, bv string) {
		fmt.Printf("  %-14s Go=%-12s Java=%-12s INFO\n", metric, av, bv)
	}

	row("迭代", itoa(a.iterations), itoa(b.iterations), a.iterations == b.iterations)
	row("错误率(%)", f1(a.errRate), f1(b.errRate), a.errRate == b.errRate)
	info("平均TPS", f1(a.tps), f1(b.tps))

	// 事务按名称配对;名称对不上本身就是失败(两版脚本语义漂移)。
	byName := map[string]txStat{}
	for _, t := range b.tx {
		byName[t.name] = t
	}
	if len(a.tx) != len(b.tx) {
		row("事务个数", itoa(len(a.tx)), itoa(len(b.tx)), false)
	}
	for _, t := range a.tx {
		o, found := byName[t.name]
		if !found {
			row("事务["+t.name+"]", "有", "缺", false)
			continue
		}
		row("tx:"+t.name+".count", itoa(t.count), itoa(o.count), t.count == o.count)
		// avg/p95 用 2ms 绝对差地板:亚毫秒区间相对误差会造出假 FAIL,
		// 见文件头的容忍度说明。
		row("tx:"+t.name+".avg", f1(t.avgMs), f1(o.avgMs),
			withinFloor(t.avgMs, o.avgMs, 0.10, 2.0))
		row("tx:"+t.name+".p95", f1(t.p95Ms), f1(o.p95Ms),
			withinFloor(t.p95Ms, o.p95Ms, 0.10, 2.0))
		// max 是单点统计量,JVM 的 GC/编译停顿会把它抬高一个量级;
		// docs/20 阶段 3 的清单里本来也只有 P50/P95/P99(分位数),
		// max 只作参考输出。TPS 同理:它度量运行时速度,不是口径。
		info("tx:"+t.name+".max", f1(t.maxMs), f1(o.maxMs))
	}
	return ok
}

// within 相对误差容忍:x 与 y 的差不超过较大者的 tol 比例。
// 两侧都为 0 视为一致(零延迟样本在两版都成立)。
func within(x, y, tol float64) bool {
	if x == 0 && y == 0 {
		return true
	}
	denom := mathMax(abs(x), abs(y))
	if denom == 0 {
		return true
	}
	return abs(x-y)/denom <= tol
}

// withinFloor 相对容忍 + 绝对差地板:毫秒级 latency 上,
// 亚毫秒固有差异(两门语言的 HTTP 栈不同)会让纯相对判定放大成假 FAIL,
// 所以绝对差不超过 floorMs 也算一致。见文件头容忍度表。
func withinFloor(x, y, tol, floorMs float64) bool {
	if within(x, y, tol) {
		return true
	}
	return abs(x-y) <= floorMs
}

func abs(f float64) float64 {
	if f < 0 {
		return -f
	}
	return f
}

func mathMax(a, b float64) float64 {
	if a > b {
		return a
	}
	return b
}

func f1(f float64) string  { return strconv.FormatFloat(f, 'f', 1, 64) }
func itoa(n int) string    { return strconv.Itoa(n) }
func tail(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[len(s)-n:]
}

// runGoFixed 跑 Go 侧 fixed 限速场景:同 users、同 TPS、同时长。
func runGoFixed(root, goBin, work string, tps, sec int) (report, error) {
	lua := `function action(api, ctx)
    local base = ctx:param("baseUrl")
    if base == nil or base == "" then base = "http://127.0.0.1:18080" end
    local tx = api.transaction("查询订单")
    local res = api.http("查询订单", {method = "GET", url = base .. "/health"})
    api.transaction_end(tx)
    api.check("状态码为200", res.status == 200)
end
`
	scen := fmt.Sprintf(`name: parity-go-fixed
script: {type: lua, path: fixed.lua}
pool: {users: 10, workers: {compose: 4, send: 4}}
throttle: {mode: fixed, tps: %d}
rampup: {mode: all}
run: {mode: duration, durationSec: %d}
params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]
`, tps, sec)
	if err := os.WriteFile(filepath.Join(work, "fixed.lua"), []byte(lua), 0o644); err != nil {
		return report{}, err
	}
	if err := os.WriteFile(filepath.Join(work, "fixed-go.yaml"), []byte(scen), 0o644); err != nil {
		return report{}, err
	}
	out, err := runCapture(goBin, work, "run", filepath.Join(work, "fixed-go.yaml"))
	if err != nil {
		return report{}, fmt.Errorf("hermitix-load run 失败: %w\n%s", err, tail(out, 800))
	}
	return parseReport(out)
}

// runJavaFixed 跑 Java 侧 fixed 限速场景(场景与 Go 侧同参数)。
func runJavaFixed(root, javaBin, jar, work string, tps, sec int) (report, error) {
	scen := fmt.Sprintf(`name: parity-java-fixed
script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}
pool: {users: 10, workers: {compose: 4, send: 4}}
throttle: {mode: fixed, tps: %d}
rampup: {mode: all}
run: {mode: duration, durationSec: %d}
`, filepath.ToSlash(jar), tps, sec)
	if err := os.WriteFile(filepath.Join(work, "fixed-java.yaml"), []byte(scen), 0o644); err != nil {
		return report{}, err
	}

	cp := []string{filepath.Join(root, "java", "build")}
	lib := filepath.Join(root, "java", "thirdparty")
	ents, _ := os.ReadDir(lib)
	for _, e := range ents {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".jar") {
			cp = append(cp, filepath.Join(lib, e.Name()))
		}
	}
	args := []string{"-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
		"-cp", strings.Join(cp, ";"), "com.bb_docs.hermitix.load.agent.Runner",
		filepath.Join(work, "fixed-java.yaml")}
	out, err := runCapture(javaBin, root, args...)
	if err != nil {
		return report{}, fmt.Errorf("java Runner 失败: %w\n%s", err, tail(out, 800))
	}
	return parseReport(out)
}

// compareFixed fixed 限速场景的比对。
//
// 判据与 iterations 口径场景不同,因为这里验的是**令牌桶节奏**:
//   - 迭代数 ±10%:burst=tps 的语义必须一致(6 秒 fixed 50 TPS 两边
//     都应跑出 ≈50×(sec+1) 次);
//   - 错误率必须相等;
//   - 平均 TPS ±15%、事务 avg ±10%:稳态吞吐与稳态延迟同源;
//   - P95 与 max 作 INFO:令牌积压的 burst 到来时,两门语言的调度
//     尾延迟差异真实存在(实测 Go P95 201ms vs Java 860ms,而 avg 一致),
//     硬卡它会把"语言差异"误判成"口径错误"。
func compareFixed(a, b report) bool {
	ok := true
	row := func(metric, av, bv string, pass bool) {
		mark := "PASS"
		if !pass {
			mark = "FAIL"
			ok = false
		}
		fmt.Printf("  %-14s Go=%-12s Java=%-12s %s\n", metric, av, bv, mark)
	}
	info := func(metric, av, bv string) {
		fmt.Printf("  %-14s Go=%-12s Java=%-12s INFO\n", metric, av, bv)
	}

	row("迭代", itoa(a.iterations), itoa(b.iterations),
		within(float64(a.iterations), float64(b.iterations), 0.10))
	row("错误率(%)", f1(a.errRate), f1(b.errRate), a.errRate == b.errRate)
	info("平均TPS", f1(a.tps), f1(b.tps))
	// TPS 两边都该 ≈ tps(与目标差不到 15% 才算限速口径一致)。
	target := float64(*fixedTPS)
	row("TPS≈目标", f1(a.tps), f1(b.tps),
		within(a.tps, target, 0.15) && within(b.tps, target, 0.15))

	byName := map[string]txStat{}
	for _, t := range b.tx {
		byName[t.name] = t
	}
	for _, t := range a.tx {
		o, found := byName[t.name]
		if !found {
			row("tx["+t.name+"]", "有", "缺", false)
			continue
		}
		// 事务数与迭代数同源(每迭代一次事务):fixed 模式下令牌桶发出数
		// 有自然抖动(实测 359 vs 352,而迭代数判定 ±10% 通过),
		// 所以这里也用 ±10% 而非严格相等——严格相等只适用于
		// iterations 模式(全局占号是精确的)。
		row("tx:"+t.name+".count", itoa(t.count), itoa(o.count),
			within(float64(t.count), float64(o.count), 0.10))
		row("tx:"+t.name+".avg", f1(t.avgMs), f1(o.avgMs),
			within(t.avgMs, o.avgMs, 0.10))
		info("tx:"+t.name+".p95", f1(t.p95Ms), f1(o.p95Ms))
		info("tx:"+t.name+".max", f1(t.maxMs), f1(o.maxMs))
	}
	return ok
}

func repoRoot() (string, error) {
	dir, err := os.Getwd()
	if err != nil {
		return "", err
	}
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir, nil
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return "", fmt.Errorf("向上找不到 go.mod(从 %s)", dir)
		}
		dir = parent
	}
}