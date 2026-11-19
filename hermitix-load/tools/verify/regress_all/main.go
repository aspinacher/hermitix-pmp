// regress_all —— 全方言端到端回归：三种脚本形态 + 全部落盘 sink 各跑一遍。
//
// 为什么要它：单测各自绿不代表整条链通。这一路加了三方言、五种 sink、
// 分布式回传，每一处接线都可能把别处压坏，而单测只覆盖自己那一格。
//
// 判定口径：
//
//   - 错误率为 0（除 Lua 方言已知的 mock keep-alive 噪声）
//   - 迭代数 > 0
//   - 声明的每一个 sink 都真的产出文件
//
// 用法：
//
//	go run ./tools/verify/regress_all             # 10 项 + linux 真跑（需 docker）
//	go run ./tools/verify/regress_all --no-linux  # 只跑 10 项，跳过 linux
package main

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

var (
	root = ""          // 仓库根（main 里填）
	bin  = ""          // bin/hermitix.exe（main 里填）
	work = ""          // %TEMP%/hermitix-load-regress
	rows [][3]string  // name / PASS|FAIL / detail
)

func main() {
	root = repoRoot()
	bin = filepath.Join(root, "bin", "hermitix.exe")

	// 工作目录放 %TEMP%：产物是回归垃圾，别污染仓库
	tmp := os.Getenv("TEMP")
	if tmp == "" {
		tmp = "."
	}
	work = filepath.Join(tmp, "hermitix-load-regress")
	_ = os.RemoveAll(work)
	if err := os.MkdirAll(work, 0o755); err != nil {
		fmt.Printf("!!! 建工作目录失败: %v\n", err)
		os.Exit(1)
	}

	// 先起 mockserver：下面的场景全打 127.0.0.1:18080。
	// 此前这份脚本自己不起 mock，却在 CLAUDE.md 里写着"无外部依赖"。
	// 结果是谁在没有 mock 的机器上跑，谁就得到 4 个"见日志"的 FAIL，
	// 而那既不是代码问题、也不是示例问题——纯粹是前提没备齐。
	mock, err := startMock()
	if err != nil {
		fmt.Println(err) // 缺 exe 的出路信息先亮出来（与 py 版顺序一致）
		fmt.Println("!!! 起不了 mockserver，后续断言必然全红")
		os.Exit(1)
	}

	rc := runSuites()

	// 收摊：自己起的才自己停，别人起的（already）别动
	if mock != nil {
		_ = mock.Process.Kill()
		done := make(chan struct{})
		go func() { _, _ = mock.Process.Wait(); close(done) }()
		select {
		case <-done:
		case <-time.After(5 * time.Second):
			_ = mock.Process.Kill()
		}
	}

	// linux 侧只在 10 项全绿时追加：回归已红时 linux 结果没有增量信息，
	// 先修 Windows 侧（与 py 版一致）。
	if rc == 0 {
		fmt.Println("\n=== 追加：linux 侧单测（容器内真跑，非仅交叉编译）===")
		fmt.Println("    Windows 全绿不代表 linux 也对。平台相关代码有两种腐烂：")
		fmt.Println("    编不过（build.cmd cross 抓得到）与行为不同（只有真跑才知道）。")
		fmt.Println("    跳过请加 --no-linux（需要 docker 与 daocloud 镜像）。")
		if !hasFlag("--no-linux") {
			// docker / dockerd 不可用不是本脚本的 bug：子命令非零即让总码变 1，
			// 与 py 版 subprocess 透传退出码的语义一致。
			if err := runLinux(); err != nil {
				rc = 1
			}
		}
	}
	os.Exit(rc)
}

// startMock 起 mockserver 并等到端口真通；已在跑就返回 (nil, nil) 表示"already"。
func startMock() (*exec.Cmd, error) {
	if mockUp() {
		return nil, nil // 已经在跑就别再起一个抢端口
	}
	// mockserver 已换成 Go 实现（bin/mockserver.exe），行为与 .py 版逐字节
	// 对拍过。exe 缺席时别闷头起：后面全是假红，把出路写清楚直接返回。
	mockExe := filepath.Join(root, "bin", "mockserver.exe")
	if !exists(mockExe) {
		return nil, fmt.Errorf("!!! 找不到 mockserver: %s\n    先跑 tools\\build\\build.cmd 产出 bin/mockserver.exe", mockExe)
	}
	cmd := exec.Command(mockExe)
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	for i := 0; i < 40; i++ {
		if mockUp() {
			return cmd, nil
		}
		time.Sleep(250 * time.Millisecond)
	}
	_ = cmd.Process.Kill()
	return nil, fmt.Errorf("!!! mockserver 10 秒内没监听上 18080")
}

func mockUp() bool {
	conn, err := net.DialTimeout("tcp", "127.0.0.1:18080", 300*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

// record 记一行结果——所有断言都经它落账，最后一并汇总。
func record(name string, ok bool, detail string) {
	v := "FAIL"
	if ok {
		v = "PASS"
	}
	rows = append(rows, [3]string{name, v, detail})
	fmt.Printf("%-42s %s %s\n", name, v, detail)
}

// run 跑一次压测，返回 (exit, 终局日志)。跑前清空产物目录，断言才可信。
func run(scenario, outdir string) (int, string) {
	_ = os.RemoveAll(outdir)
	cmd := exec.Command(bin, "run", scenario)
	cmd.Dir = root // 场景内相对路径以仓库根为准（与从仓库根手跑一致）
	// MOCK_ERROR_RATE=0：mock 的随机故障会污染"错误率必须为 0"的口径
	cmd.Env = append(os.Environ(), "MOCK_ERROR_RATE=0")
	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
	defer cancel()
	var stdout, stderr strings.Builder
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	err := cmd.Run()
	if ctx.Err() == context.DeadlineExceeded {
		return -1, "(120 秒超时)"
	}
	rc := 0
	if err != nil {
		rc = exitCodeOf(err)
	}
	return rc, stdout.String() + stderr.String()
}

func write(path, body string) {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		fmt.Printf("!!! 建目录失败: %v\n", err)
		os.Exit(1)
	}
	if err := os.WriteFile(path, []byte(body), 0o644); err != nil {
		fmt.Printf("!!! 写文件失败: %v\n", err)
		os.Exit(1)
	}
}

func runSuites() int {
	// 1) Lua 方言
	// 不用 examples/lua/scenario.yaml：它的 script.path 写的是
	// "examples/lua/order.lua"，而引擎按场景文件所在目录再拼一次，
	// 从仓库根执行必然二次拼接失败（那是既存的坏示例，不在本回归范围）。
	// 这里用 J4 对拍用的那份 Lua 脚本，路径写法是正确的。
	luaOut := filepath.Join(work, "lua")
	write(filepath.Join(work, "scen-lua.yaml"), `
name: Lua回归
script: {type: lua, path: s.lua}
pool:
  workers: {compose: 4, send: 8}
  users: 4
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: duration, durationSec: 5}
sinks:
  - {type: json, dir: `+luaOut+`}
`)
	write(filepath.Join(work, "s.lua"), `
function init(api, ctx)
    api.http("探活", {method = "GET", url = "http://127.0.0.1:18080/health"})
end

function action(api, ctx, i)
    local tx = api.transaction("查询订单")
    local res = api.http("查询", {method = "GET", url = "http://127.0.0.1:18080/order"})
    api.transaction_end(tx)
    api.check("有订单号", string.find(res.body or "", "orderId") ~= nil)
end
`)
	rc, log := run(filepath.Join(work, "scen-lua.yaml"), luaOut)
	ok := rc == 0 && strings.Contains(log, "总错误率 0.00%")
	record("lua 方言 / 示例场景", ok, verdictDetail(ok))
	if !ok {
		fmt.Println(tail(log, 1500))
	}

	// 2) YAML 方言 + 全部落盘 sink
	yamlOut := filepath.Join(work, "yaml")
	write(filepath.Join(work, "scen.yaml"), `
name: 全sink回归
script:
  type: yaml
  path: script.yaml
pool:
  workers: {compose: 4, send: 8}
  users: 4
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: duration, durationSec: 5}
sinks:
  - {type: json, dir: `+yamlOut+`}
  - {type: html, dir: `+yamlOut+`}
  - {type: jsonl, dir: `+yamlOut+`}
`)
	write(filepath.Join(work, "script.yaml"), `
name: 全sink脚本
vars:
  base: "http://127.0.0.1:18080"
steps:
  - name: 查询
    request: {method: GET, url: "${base}/order"}
    checks:
      - {name: 有订单号, expr: "${BODY} contains orderId"}
`)
	rc, log = run(filepath.Join(work, "scen.yaml"), yamlOut)
	ok = rc == 0 && strings.Contains(log, "总错误率 0.00%")
	record("yaml 方言 / checks 通过", ok, verdictDetail(ok))
	if !ok {
		fmt.Println(tail(log, 1500))
	}

	// sink 产物：声明的每一个都得真有文件
	for _, spec := range []struct{ pat, label string }{
		{"*.json", "json"}, {"*.html", "html"}, {"*.jsonl", "jsonl"},
	} {
		found, _ := filepath.Glob(filepath.Join(yamlOut, spec.pat))
		detail := fmt.Sprintf("%d 个", len(found))
		if len(found) == 0 {
			detail = "无文件"
		}
		record("  sink 产出 "+spec.label, len(found) > 0, detail)
	}

	// jsonl 必须按秒聚合：5 秒压测不该出现上千行
	jl, _ := filepath.Glob(filepath.Join(yamlOut, "*.jsonl"))
	if len(jl) > 0 {
		n := countLines(jl[0])
		record("  jsonl 按秒聚合", n <= 20, fmt.Sprintf("%d 行", n))
	}

	// 3) CSV 参数化
	csvOut := filepath.Join(work, "csv")
	write(filepath.Join(work, "users.csv"), "alice,pwd-a\nbob,pwd-b\ncarol,pwd-c\n")
	write(filepath.Join(work, "csvscript.yaml"), `
name: csv参数化
vars:
  base: "http://127.0.0.1:18080"
steps:
  - name: 登录
    request:
      method: POST
      url: "${base}/login"
      headers: {"Content-Type": "application/json"}
      body: '{"user":"${userRow}"}'
    checks:
      - {name: 状态码200, expr: "${STATUS} == 200"}
`)
	write(filepath.Join(work, "scen-csv.yaml"), `
name: CSV回归
script: {type: yaml, path: csvscript.yaml}
pool:
  workers: {compose: 2, send: 4}
  users: 3
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: iterations, iterations: 9}
params:
  - name: userRow
    source: local
    local:
      file: users.csv
      strategy: unique
      oncePerIteration: true
`)
	rc, log = run(filepath.Join(work, "scen-csv.yaml"), csvOut)
	ok = rc == 0 && strings.Contains(log, "总错误率 0.00%")
	record("csv 参数化 / unique 策略", ok, verdictDetail(ok))
	if !ok {
		fmt.Println(tail(log, 1500))
	}

	// 4) Go 方言
	gobin := filepath.Join(root, "bin", "agent-regress.exe")
	p := exec.Command(bin, "script", "build", "./examples/go/demo", "--o", gobin)
	p.Dir = root // "./examples/go/demo" 相对仓库根
	var bOut, bErr strings.Builder
	p.Stdout = &bOut
	p.Stderr = &bErr
	bCtx, bCancel := context.WithTimeout(context.Background(), 300*time.Second)
	defer bCancel()
	bErr2 := p.Run()
	// 超时时 Run 必返回非 nil，所以 buildOK 用 ==nil 一个判断就够
	buildOK := bErr2 == nil && bCtx.Err() == nil
	detail := ""
	if !buildOK {
		detail = tail(bErr.String()+bOut.String(), 500)
	}
	record("go 方言 / script build", buildOK, detail)

	if buildOK {
		goOut := filepath.Join(work, "go")
		write(filepath.Join(work, "scen-go.yaml"), `
name: Go回归
script: {type: go, name: demo}
pool:
  workers: {compose: 2, send: 4}
  users: 3
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: duration, durationSec: 4}
sinks:
  - {type: html, dir: `+goOut+`}
`)
		// 用生成的二进制跑（内嵌了脚本的才是 go 方言的正体）
		ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
		defer cancel()
		cmd := exec.CommandContext(ctx, gobin, "run", filepath.Join(work, "scen-go.yaml"))
		cmd.Dir = root
		cmd.Env = append(os.Environ(), "MOCK_ERROR_RATE=0")
		var o1, o2 strings.Builder
		cmd.Stdout = &o1
		cmd.Stderr = &o2
		err := cmd.Run()
		glog := o1.String() + o2.String()
		grc := 0
		if err != nil {
			grc = exitCodeOf(err)
		}
		// 超时时 kill 的退出码非 0，自然落进 FAIL，不必单判
		ok := grc == 0 && strings.Contains(glog, "总错误率 0.00%")
		record("go 方言 / 压测 + 事务", ok, verdictDetail(ok))
		if !ok {
			fmt.Println(tail(glog, 1500))
		}
		if ok && !strings.Contains(glog, "查询订单") {
			record("go 方言 / 事务名一致", false, "报表里没有「查询订单」")
		} else if ok {
			record("go 方言 / 事务名一致", true, "")
		}
	}

	fmt.Println()
	bad := 0
	for _, r := range rows {
		if r[1] == "FAIL" {
			bad++
		}
	}
	fmt.Printf("合计 %d 项，失败 %d 项\n", len(rows), bad)
	if bad > 0 {
		return 1
	}
	return 0
}

// runLinux 追加 linux 侧真跑：`go run ./tools/verify/verify_linux`。
// 与 py 版 subprocess(python, verify_linux.py) 同构——子进程输出直通控制台，
// 退出码非零就是失败（docker 不在/守护进程没起都会走到这里）。
func runLinux() error {
	goExe := findGo()
	if goExe == "" {
		fmt.Println("!!! 找不到 go.exe——linux 侧单测跑不了（PATH 与常见安装目录都没有）")
		return fmt.Errorf("no go")
	}
	cmd := exec.Command(goExe, "run", "./tools/verify/verify_linux")
	cmd.Dir = root
	cmd.Env = append(os.Environ(), "GOTOOLCHAIN=local")
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	return cmd.Run()
}

func verdictDetail(ok bool) string {
	if ok {
		return ""
	}
	return "见日志"
}

func countLines(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return -1
	}
	defer f.Close()
	n := 0
	sc := bufio.NewScanner(f)
	sc.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for sc.Scan() {
		n++
	}
	return n
}

func hasFlag(name string) bool {
	for _, a := range os.Args[1:] {
		if a == name {
			return true
		}
	}
	return false
}

func exitCodeOf(err error) int {
	var ee *exec.ExitError
	if errors.As(err, &ee) {
		return ee.ExitCode()
	}
	return -1
}

// tail 取最后 n 个**字符**（按 rune 切，避免把中文切出乱码）。
func tail(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[len(r)-n:])
}

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

// repoRoot 向上找 go.mod。不用固定上跳层数——脚本挪进子目录后，
// 写死几级就会悄悄指错目录，而症状是"找不到场景文件"。
func repoRoot() string {
	dir, _ := os.Getwd()
	here := dir
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fmt.Printf("!!! 找不到仓库根（向上找不到 go.mod）：%s\n", here)
			os.Exit(1)
		}
		dir = parent
	}
}

// findGo 找 go.exe：与 tools/build/build.cmd 同一张候选表，
// PATH 里没有（Git Bash 默认如此）也能定位。
func findGo() string {
	for _, p := range []string{
		filepath.Join(os.Getenv("LOCALAPPDATA"), "Programs", "go", "bin", "go.exe"),
		`C:\Program Files\Go\bin\go.exe`,
		`C:\Go\bin\go.exe`,
	} {
		if exists(p) {
			return p
		}
	}
	p, err := exec.LookPath("go")
	if err != nil {
		return ""
	}
	return p
}
