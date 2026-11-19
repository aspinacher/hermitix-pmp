// smoke 对新栈的引擎服务链做一遍**可重复**的端到端验收。
//
// 背景：serve + zip + lua + report 的验收此前全是临时脚本（随会话即弃），
// 单机单测(180 项)验证不了"服务端起得来、包跑得完、报表出得来"这条链。
// 本工具把那条链固化成一条命令：
//
//	go run ./tools/lib/smoke
//
// 步骤：临时工作区 → mockserver → serve(随机端口+发现文件) → 写场景 →
// run/start → 轮询到结束 → 校验 report(迭代>0、错误率 0、秒桶带样本) →
// 收口(杀进程删目录)。
package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

func main() {
	var err error
	if len(os.Args) > 1 && os.Args[1] == "-dist" {
		err = runDist()
	} else {
		err = run()
	}
	if err != nil {
		fmt.Println("!!! 冒烟失败:", err)
		os.Exit(1)
	}
	fmt.Println("\n========== 冒烟验收: 通过 ==========")
}

func run() error {
	root, err := repoRoot()
	if err != nil {
		return err
	}

	// 1) 临时工作区 + 场景(jar 形态,脚本即 bin/demo.jar 的源码示例)
	ws, err := os.MkdirTemp("", "hermitix-load-smoke-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(ws)
	if err := os.MkdirAll(filepath.Join(ws, "scenarios"), 0o755); err != nil {
		return err
	}
	// demo.jar 不在 PATH 也能跑:场景脚本用 jar 形态,引擎按三级路径找
	if _, err := os.Stat(filepath.Join(root, "bin", "demo.jar")); err != nil {
		return fmt.Errorf("bin/demo.jar 不存在——先 tools\\build\\java.cmd jar")
	}
	if err := copyFile(filepath.Join(root, "bin", "demo.jar"),
		filepath.Join(ws, "demo.jar")); err != nil {
		return err
	}
	scen := "name: 冒烟验收\n" +
		"script: {type: go, path: demo.jar, name: com.bb_docs.hermitix.load.example.DemoScript}\n" +
		"pool: {users: 5, workers: {compose: 2, send: 2}}\n" +
		"throttle: {mode: closed}\n" +
		"rampup: {mode: all}\n" +
		"run: {mode: duration, durationSec: 4}\n"
	if err := os.WriteFile(filepath.Join(ws, "scenarios", "smoke.yaml"),
		[]byte(scen), 0o644); err != nil {
		return err
	}

	// 2) mockserver(被测替身;已在跑就复用)
	mock := startMock(root, ws)
	defer mock.kill()

	// 3) serve(随机端口 + 发现文件)
	serve, base, err := startServe(root, ws)
	if err != nil {
		return err
	}
	defer serve.kill()
	fmt.Println("serve 已起:", base)

	// 4) 启动压测并轮询到结束
	if _, err := post(base+"/api/run/start",
		`{"file":"scenarios/smoke.yaml"}`); err != nil {
		return fmt.Errorf("run/start 失败: %w", err)
	}
	deadline := time.Now().Add(60 * time.Second)
	for {
		body, err := get(base + "/api/run/snapshot")
		if err != nil {
			return err
		}
		var snap struct {
			Running bool `json:"running"`
		}
		if err := json.Unmarshal(body, &snap); err != nil {
			return err
		}
		if !snap.Running {
			break
		}
		if time.Now().After(deadline) {
			return fmt.Errorf("压测 60 秒未结束")
		}
		time.Sleep(500 * time.Millisecond)
	}

	// 5) 终局校验:迭代>0、错误率 0、事务数与迭代一致(1:1)
	body, err := get(base + "/api/run/report")
	if err != nil {
		return err
	}
	// serve 的 report 是 {"report":"<内层 json 字符串>"}——解两层
	// (与桌面 run_report 同一套形状)。
	var outer struct {
		Report *string `json:"report"`
	}
	if err := json.Unmarshal(body, &outer); err != nil {
		return err
	}
	if outer.Report == nil {
		return fmt.Errorf("report 为 null——终局摘要没落(serve 链路断)")
	}
	var rep struct {
		Total struct {
			Iterations int `json:"iterations"`
			Errors     map[string]int
			Tx         map[string]struct {
				LatencyStat struct {
					Count   int       `json:"count"`
					Samples []float64 `json:"samples"`
				} `json:"latencyStat"`
			} `json:"tx"`
		} `json:"total"`
		ErrorRate float64 `json:"errorRate"`
	}
	if err := json.Unmarshal([]byte(*outer.Report), &rep); err != nil {
		return err
	}
	total := rep.Total
	fmt.Printf("迭代 %d  错误率 %.2f%%\n", total.Iterations, rep.ErrorRate*100)
	if total.Iterations <= 0 {
		return fmt.Errorf("迭代数为 0")
	}
	if rep.ErrorRate != 0 {
		return fmt.Errorf("错误率非 0: %v", total.Errors)
	}
	for name, tx := range total.Tx {
		if tx.LatencyStat.Count != total.Iterations {
			return fmt.Errorf("事务 %s 次数(%d) ≠ 迭代(%d)——口径漂移",
				name, tx.LatencyStat.Count, total.Iterations)
		}
		if len(tx.LatencyStat.Samples) == 0 {
			return fmt.Errorf("事务 %s 的样本池为空——分位数会失真", name)
		}
	}

	// 6) 秒桶端点(分布式转发的数据源)要有货且带样本
	sec, err := get(base + "/api/run/seconds?since=0")
	if err != nil {
		return err
	}
	if !strings.Contains(string(sec), "\"samples\":[") {
		return fmt.Errorf("秒桶里没有 samples——跨代理分位数会全是 0")
	}
	fmt.Println("秒桶(含样本池)正常——跨代理分位数的数据源在位")
	return nil
}

// runDist 跑**分布式**链:serve(执行本体) + controller(下发/汇聚) +
// agent(执行节点)。校验的是"分片下发 → 代理执行 → 秒桶转发 →
// 汇聚与引擎本地差值 0"——重构最大的新增面,只有它绿了分布式才算活着。
func runDist() error {
	root, err := repoRoot()
	if err != nil {
		return err
	}
	// 优先 cargo 的新产物(bin/ 是 build.cmd rust 拷的快照——
	// 只 cargo build 后 bin/ 里还是旧代理,冒烟测的就不是刚改的代码,
	// 实测:收尾补拉/游标/日志全不在,差值 777 查了半天原来是版本旧)
	agentExe := filepath.Join(root, "agent-rs", "target", "release", "hermitix-load-agent.exe")
	if _, err := os.Stat(agentExe); err != nil {
		agentExe = filepath.Join(root, "bin", "hermitix-load-agent.exe")
		if _, err := os.Stat(agentExe); err != nil {
			return fmt.Errorf("没有代理可执行——先 tools\\build\\build.cmd rust")
		}
	}

	ws, err := os.MkdirTemp("", "hermitix-load-smokedist-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(ws)
	if _, err := os.Stat(filepath.Join(root, "bin", "demo.jar")); err != nil {
		return fmt.Errorf("bin/demo.jar 不存在——先 tools\\build\\java.cmd jar")
	}
	if err := copyFile(filepath.Join(root, "bin", "demo.jar"),
		filepath.Join(ws, "demo.jar")); err != nil {
		return err
	}

	mock := startMock(root, ws)
	defer mock.kill()

	// serve(执行本体)
	serve, base, err := startServe(root, ws)
	if err != nil {
		return err
	}
	defer serve.kill()

	// controller(固定高位端口——本机联调约定,被占就失败并提示)
	const ctrlPort = "18321"
	ctrl, err := startController(root, ws, ctrlPort)
	if err != nil {
		return err
	}
	defer ctrl.kill()
	ctrlBase := "http://127.0.0.1:" + ctrlPort

	// agent(HERMITIX_ENGINE 指向刚起的 serve)
	agent, err := startAgent(root, ws, agentExe, ctrlBase, base)
	if err != nil {
		return err
	}
	defer agent.kill()

	// 等注册(代理 5 秒一搏,最多等 20 秒)
	registered := false
	for i := 0; i < 40; i++ {
		body, err := get(ctrlBase + "/api/controller/agents")
		if err == nil && strings.Contains(string(body), "smoke-agent") {
			registered = true
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	if !registered {
		return fmt.Errorf("代理 20 秒未注册(controller/agent 日志在 %s)", ws)
	}
	fmt.Println("代理已注册")

	// 下发(4 用户,closed 模式 4 秒)
	scen := "name: 分布式冒烟\n" +
		"script: {type: go, path: demo.jar, name: com.bb_docs.hermitix.load.example.DemoScript}\n" +
		"pool: {users: 4, workers: {compose: 2, send: 2}}\n" +
		"throttle: {mode: closed}\n" +
		"rampup: {mode: all}\n" +
		"run: {mode: duration, durationSec: 4}\n"
	body, _ := json.Marshal(map[string]any{
		"scenario": scen, "users": 4, "tps": 0, "durationSec": 0})
	if _, err := post(ctrlBase+"/api/controller/start", string(body)); err != nil {
		return fmt.Errorf("下发失败: %w", err)
	}

	// 等汇聚出数(最多 40 秒)
	var iters int
	deadline := time.Now().Add(40 * time.Second)
	for {
		// serve 存活探针:死于运行中就立刻报(而不是傻等 40 秒)
		if _, err := get(base + "/api/ping"); err != nil {
			return fmt.Errorf("serve 死于运行中(看 serve.log): %w", err)
		}
		mb, err := get(ctrlBase + "/api/controller/metrics")
		if err == nil {
			var m map[string]map[string]any
			if json.Unmarshal(mb, &m) == nil {
				for _, v := range m {
					if f, ok := v["iterations"].(float64); ok && f > 0 {
						iters = int(f)
					}
				}
			}
		}
		if iters > 0 && time.Now().After(deadline.Add(-30*time.Second)) {
			break
		}
		if time.Now().After(deadline) {
			break
		}
		time.Sleep(time.Second)
	}
	if iters <= 0 {
		return fmt.Errorf("汇聚 40 秒无数据——秒桶转发链路断")
	}

	// **等代理的收尾补拉完成**再对照:代理要等自己的 2 秒轮询看到
	// running=false 才做 final drain——太早对照就是"差值 196"这种
	// 假阳性(实测)。以 Controller 事件流的 task_finished 为准,
	// 这正是事件协议存在的意义。
	finished := false
	for i := 0; i < 30; i++ {
		eb, err := get(ctrlBase + "/api/controller/events")
		if err == nil && strings.Contains(string(eb), "task_finished") &&
			strings.Contains(string(eb), "smoke-agent") {
			finished = true
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	if !finished {
		return fmt.Errorf("15 秒未见 task_finished 事件——事件链路断")
	}

	// **对照前必须重读**汇聚数:上面轮询循环里的 iters 是循环 break
	// 时的旧值(早于代理收尾补拉落地)——拿它对照就是假阳性
	// (实测:循环值 30122 vs 事件后真值 43204,"差值 13082"全是它)。
	mb, err := get(ctrlBase + "/api/controller/metrics")
	if err != nil {
		return err
	}
	var m map[string]map[string]any
	if err := json.Unmarshal(mb, &m); err != nil {
		return err
	}
	iters = 0
	for _, v := range m {
		if f, ok := v["iterations"].(float64); ok && f > 0 {
			iters = int(f)
		}
	}

	// 对照:引擎本地终局 vs Controller 汇聚(差值必须 0——
	// 收尾补拉之后这是硬承诺)
	rb, err := get(base + "/api/run/report")
	if err != nil {
		return err
	}
	var outer struct {
		Report *string `json:"report"`
	}
	if json.Unmarshal(rb, &outer) != nil || outer.Report == nil {
		return fmt.Errorf("引擎终局 report 为 null")
	}
	var rep struct {
		Total struct {
			Iterations int `json:"iterations"`
		} `json:"total"`
	}
	if err := json.Unmarshal([]byte(*outer.Report), &rep); err != nil {
		return err
	}
	fmt.Printf("引擎本地 %d  Controller 汇聚 %d\n", rep.Total.Iterations, iters)
	if rep.Total.Iterations != iters {
		// 诊断:dump 引擎秒桶环求和——区分"桶没进环"(引擎侧丢)
		// 与"桶没被代理转发"(链路侧丢)
		sb, _ := get(base + "/api/run/seconds?since=0")
		var ring struct {
			Buckets []struct {
				Ts         int `json:"ts"`
				Iterations int `json:"iterations"`
			} `json:"buckets"`
			Cursor int64 `json:"cursor"`
		}
		ringSum := 0
		if json.Unmarshal(sb, &ring) == nil {
			for _, b := range ring.Buckets {
				ringSum += b.Iterations
			}
		}
		return fmt.Errorf("汇聚差值 %d ≠ 0;引擎环内 %d 秒桶共 %d 迭代(cursor=%d)——环内少=引擎侧丢,环内齐=转发丢",
			rep.Total.Iterations-iters, len(ring.Buckets), ringSum, ring.Cursor)
	}
	fmt.Println("分布式链路完整:分片/执行/转发/汇聚全通,差值 0")
	return nil
}

func startController(root, ws, port string) (*proc, error) {
	java := findJava()
	if java == "" {
		return nil, fmt.Errorf("找不到 java")
	}
	cp := filepath.Join(root, "java", "build") + ";" + thirdparty(root)
	c := exec.Command(java, "-Dstdout.encoding=UTF-8",
		"-cp", cp, "com.bb_docs.hermitix.load.controller.Main", "--port", port)
	c.Dir = ws
	logf := mustLog(ws, "controller.log")
	c.Stdout = logf
	c.Stderr = logf
	if err := c.Start(); err != nil {
		return nil, err
	}
	// 等端口就绪
	for i := 0; i < 20; i++ {
		if _, err := get("http://127.0.0.1:" + port + "/api/controller/agents"); err == nil {
			return &proc{cmd: c}, nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	(&proc{cmd: c}).kill()
	return nil, fmt.Errorf("controller 10 秒未就绪(看 controller.log)")
}

func startAgent(root, ws, agentExe, ctrlBase, engineBase string) (*proc, error) {
	c := exec.Command(agentExe, "--controller", ctrlBase, "--id", "smoke-agent")
	c.Dir = ws
	c.Env = append(os.Environ(), "HERMITIX_ENGINE="+engineBase)
	logf := mustLog(ws, "agent.log")
	c.Stdout = logf
	c.Stderr = logf
	if err := c.Start(); err != nil {
		return nil, err
	}
	return &proc{cmd: c}, nil
}

// ---- 进程包装 ----

type proc struct {
	cmd *exec.Cmd
}

func (p *proc) kill() {
	if p != nil && p.cmd != nil && p.cmd.Process != nil {
		_ = p.cmd.Process.Kill()
		_, _ = p.cmd.Process.Wait()
	}
}

func startMock(root, ws string) *proc {
	p := filepath.Join(root, "bin", "mockserver.exe")
	if _, err := os.Stat(p); err != nil {
		fmt.Println("mockserver 不在,尝试构建……")
		if err := runCmd(root, "tools\\build\\build.cmd", "tools"); err != nil {
			fmt.Println("(mockserver 构建失败——若 18080 已有服务在跑则无碍)")
			return nil
		}
	}
	c := exec.Command(p)
	c.Stdout = mustLog(ws, "mock.log")
	c.Stderr = c.Stdout
	var pa *proc
	if err := c.Start(); err == nil {
		pa = &proc{cmd: c}
		time.Sleep(time.Second)
	}
	return pa
}

func startServe(root, ws string) (*proc, string, error) {
	java := findJava()
	if java == "" {
		return nil, "", fmt.Errorf("找不到 java(GraalVM/JDK 25)")
	}
	cp := filepath.Join(root, "java", "build") + ";" + thirdparty(root)
	c := exec.Command(java,
		"-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
		"--enable-native-access=ALL-UNNAMED",
		"-cp", cp, "com.bb_docs.hermitix.load.serve.Main", "--dir", ws)
	c.Dir = ws
	logf := mustLog(ws, "serve.log")
	c.Stdout = logf
	c.Stderr = logf
	if err := c.Start(); err != nil {
		return nil, "", err
	}
	p := &proc{cmd: c}

	// 等发现文件(桌面同一契约)
	disc := filepath.Join(ws, "engine.json")
	for i := 0; i < 40; i++ {
		if b, err := os.ReadFile(disc); err == nil {
			var d struct {
				Port int `json:"port"`
			}
			if json.Unmarshal(b, &d) == nil && d.Port > 0 {
				return p, fmt.Sprintf("http://127.0.0.1:%d", d.Port), nil
			}
		}
		time.Sleep(500 * time.Millisecond)
	}
	p.kill()
	return nil, "", fmt.Errorf("serve 20 秒未产出发现文件(看 serve.log)")
}

// ---- HTTP ----

func get(url string) ([]byte, error) {
	resp, err := http.Get(url)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		return nil, fmt.Errorf("%s → %d", url, resp.StatusCode)
	}
	return readAll(resp)
}

func post(url, body string) ([]byte, error) {
	resp, err := http.Post(url, "application/json", strings.NewReader(body))
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		return nil, fmt.Errorf("%s → %d", url, resp.StatusCode)
	}
	return readAll(resp)
}

func readAll(resp *http.Response) ([]byte, error) {
	defer func() { _ = resp.Body.Close() }()
	buf := make([]byte, 0, 4096)
	tmp := make([]byte, 4096)
	for {
		n, err := resp.Body.Read(tmp)
		buf = append(buf, tmp[:n]...)
		if err != nil {
			if err.Error() == "EOF" {
				return buf, nil
			}
			return buf, nil // 读流失败容错:已有的部分也够用
		}
	}
}

// ---- 环境 ----

func repoRoot() (string, error) {
	dir, err := os.Getwd()
	if err != nil {
		return "", err
	}
	for i := 0; i < 8; i++ {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir, nil
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return "", fmt.Errorf("找不到仓库根(从 cwd 向上找 go.mod)")
}

func findJava() string {
	for _, c := range []string{
		filepath.Join(os.Getenv("USERPROFILE"), ".jdks", "graalvm-ce-25.0.2", "bin", "java.exe"),
		"java.exe",
	} {
		if p, err := exec.LookPath(c); err == nil {
			return p
		}
		if _, err := os.Stat(c); err == nil {
			return c
		}
	}
	return ""
}

func thirdparty(root string) string {
	base := filepath.Join(root, "java", "thirdparty")
	entries, _ := os.ReadDir(base)
	var jars []string
	for _, e := range entries {
		if strings.HasSuffix(e.Name(), ".jar") {
			jars = append(jars, filepath.Join(base, e.Name()))
		}
	}
	return strings.Join(jars, ";")
}

func copyFile(src, dst string) error {
	data, err := os.ReadFile(src)
	if err != nil {
		return err
	}
	return os.WriteFile(dst, data, 0o755)
}

func runCmd(dir string, args ...string) error {
	c := exec.Command(args[0], args[1:]...)
	c.Dir = dir
	c.Stdout = os.Stdout
	c.Stderr = os.Stderr
	return c.Run()
}

func mustLog(ws, name string) *os.File {
	f, err := os.Create(filepath.Join(ws, name))
	if err != nil {
		panic(err) // 临时目录里建日志不会失败;失败即环境异常
	}
	return f
}
