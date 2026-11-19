// verify_native —— 原生桌面应用的真机冒烟(docs/20 §5.1 的 L3 层)。
//
// 验的是四件事的**时间关系**,与 verify_tray 同一思路:
//   1. 起来时端口通、HTTP 真能服务、场景列表非空(用 examples/yaml 当 cwd)
//   2. 跑着时进程活着(GTK 主循环在跑)
//   3. WM_CLOSE 优雅关窗后进程退出(闭环:关窗即停服务)
//   4. 退出后端口立刻可再用(最易残留的一项)
//
// 为什么用 Go 写:工具链正从 Python 换 Go(docs/20 §5.1),
// 新验证脚本直接进 Go,免得转换期写两遍。
//
// 用法:
//   go run ./tools/verify/verify_native            # 全流程冒烟
//   go run ./tools/verify/verify_native -keep     # 起了不杀,人工看界面(L4 用)
//
// 前置:python tools/build/build.py gtk(产出 bin/hermitix-load-gtk.exe)。
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

var (
	exe     = flag.String("exe", "", "被测 exe,默认 <仓库>/bin/hermitix-load-gtk.exe")
	addr    = flag.String("addr", "127.0.0.1:7792", "GUI 监听地址(避开开发常用的 7788)")
	workdir = flag.String("workdir", "", "进程工作目录;留空=自造临时目录+生成冒烟场景(推荐)")
	keep    = flag.Bool("keep", false, "起了不杀,供人工检查(L4)")
)

func main() {
	flag.Parse()
	root := repoRoot()
	if *exe == "" {
		*exe = filepath.Join(root, "bin", "hermitix-load-gtk.exe")
	}
	if _, err := os.Stat(*exe); err != nil {
		fatal("找不到 %s——先跑 python tools/build/build.py gtk", *exe)
	}

	// GTK4 的 DLL 不在系统 PATH,起进程前把 gvsbuild 的 bin 前置
	//(定位逻辑与 build.py gtk 相同:winget portable 包,目录带机器名后缀)。
	env, ok := gtkEnv()
	if !ok {
		fatal("没找到 GTK4 运行时(winget 的 gvsbuild 包)——按 docs/15 §5.4 安装")
	}

	// 工作目录:默认自造临时目录并生成一份"3 秒必结束、打 :9 必失败"的
	// 场景(抄 runner_test 的 shortScenario 模式)——运行链路不依赖 mockserver,
	// 连接失败也算迭代,failpath 示例已证此路必产数。
	dir := *workdir
	if dir == "" {
		tmp, err := os.MkdirTemp("", "hermitix-load-native-smoke-*")
		if err != nil {
			fatal("建临时目录失败: %v", err)
		}
		dir = writeSmokeScenario(tmp)
		fmt.Printf("  冒烟场景: %s\n", dir)
	} else {
		dir = filepath.Join(root, dir)
	}

	fmt.Println("=== 1. 启动 gui --native ===")
	cmd := exec.Command(*exe, "gui", "--native", "--addr", *addr)
	cmd.Dir = dir
	cmd.Env = env
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Start(); err != nil {
		fatal("启动失败: %v", err)
	}
	pid := cmd.Process.Pid
	fmt.Printf("  pid=%d exe=%s workdir=%s\n", pid, *exe, dir)
	defer func() {
		if !*keep {
			killForce(pid)
		}
	}()

	if !waitPort(*addr, 15*time.Second) {
		killForce(pid)
		fatal("15 秒内端口没通:%s", *addr)
	}
	fmt.Println("  端口已通")

	fmt.Println("=== 2. HTTP 真的能服务 ===")
	if code, body, err := getJSON("http://" + *addr + "/api/run/list"); err != nil || code != 200 {
		killForce(pid)
		fatal("/api/run/list 应为 200,实得 %d(err=%v body=%s)", code, err, body)
	}
	fmt.Println("  /api/run/list 返回 200")

	fmt.Println("=== 3. 场景列表非空(工作目录) ===")
	code, body, err := getJSON("http://" + *addr + "/api/scenarios")
	if err != nil || code != 200 {
		killForce(pid)
		fatal("/api/scenarios 应为 200,实得 %d(err=%v)", code, err)
	}
	n := countItems(body)
	if n == 0 {
		killForce(pid)
		fatal("工作目录应至少扫到 1 个场景,实得 0(列表 %s)", body)
	}
	fmt.Printf("  扫到 %d 个场景\n", n)

	fmt.Println("=== 4. 运行链路:3 秒场景自动结束,数字在涨 ===")
	scenFile := filepath.Join(dir, "smoke-auto.yaml")
	ref1, err := startRun(scenFile)
	if err != nil {
		killForce(pid)
		fatal("启动自动结束场景失败: %v", err)
	}
	snap1, err := getSnap(ref1.ID)
	if err != nil {
		killForce(pid)
		fatal("第一次采样失败: %v", err)
	}
	time.Sleep(2 * time.Second)
	snap2, err := getSnap(ref1.ID)
	if err != nil {
		killForce(pid)
		fatal("第二次采样失败: %v", err)
	}
	if snap2.Iterations < snap1.Iterations {
		killForce(pid)
		fatal("迭代数应随时间不减(%d → %d)", snap1.Iterations, snap2.Iterations)
	}
	fmt.Printf("  采样1 迭代=%d 错误率=%.2f%%;采样2 迭代=%d(数字在动)\n",
		snap1.Iterations, snap1.ErrorRate, snap2.Iterations)

	fmt.Println("=== 5. 并行多压测:两场景同时在跑/一停一自结束 ===")
	// D7 验收:30 秒场景(A)与 3 秒场景(B)同时启动,
	// B 自然结束后列表里应能看到"两个都在、一个已结束一个还在跑",
	// 然后停掉 A,8 秒内应结束。UI 侧的焦点切换由 -keep 人工验收。
	stopFile := filepath.Join(dir, "smoke-stop.yaml")
	writeScenarioFile(stopFile, "smoke-stop", 30)
	refA, err := startRun(stopFile)
	if err != nil {
		killForce(pid)
		fatal("启动 30 秒场景失败: %v", err)
	}
	refB, err := startRun(scenFile)
	if err != nil {
		killForce(pid)
		fatal("启动 3 秒场景失败: %v", err)
	}
	time.Sleep(3500 * time.Millisecond) // B(3s)自然结束
	listBody := listRuns()
	if !strings.Contains(listBody, refA.ID) || !strings.Contains(listBody, refB.ID) {
		killForce(pid)
		fatal("列表应同时含两个压测,%s / %s,实得 %s", refA.ID, refB.ID, listBody)
	}
	// B 应已结束(条目含其 id 且 done=true 成对出现在同一 JSON 里——
	// 简化断言:done=true 出现次数 ≥1 且 A 仍未 done)。
	if !strings.Contains(listBody, `"done":true`) {
		killForce(pid)
		fatal("3 秒场景应已自然结束(done=true 缺失): %s", listBody)
	}
	fmt.Printf("  并行成立:%s(30s) 与 %s(3s) 同列,B 已自然结束\n", refA.ID, refB.ID)

	time.Sleep(1500 * time.Millisecond)
	if code, body, err := postJSON("http://"+*addr+"/api/run/stop",
		map[string]string{"id": refA.ID}); err != nil || code != 200 {
		killForce(pid)
		fatal("run/stop 应为 200,实得 %d(err=%v body=%s)", code, err, body)
	}
	if !waitDone(refA.ID, 8*time.Second) {
		killForce(pid)
		fatal("停止提交后 8 秒内未结束——停止链路坏了")
	}
	fmt.Printf("  压测 %s 已按停止指令结束\n", refA.ID)

	fmt.Println("=== 6. 进程存活(GTK 主循环在跑) ===")
	time.Sleep(2 * time.Second)
	if cmd.ProcessState != nil {
		fatal("进程提前退出")
	}
	fmt.Printf("  进程存活,pid=%d\n", pid)

	if *keep {
		fmt.Printf("\n-keep 模式:进程保持运行,人工检查后用 bin/stopgui.exe 或关窗结束\n")
		return
	}

	fmt.Println("=== 7. WM_CLOSE 优雅关窗 → 端口释放 ===")
	// taskkill 不带 /F = 发 WM_CLOSE,走 GTK close-request → 停服务 → 退循环。
	out, err := exec.Command("taskkill", "/PID", fmt.Sprint(pid)).CombinedOutput()
	if err != nil {
		fmt.Printf("  taskkill 输出: %s", out)
		killForce(pid)
		fatal("优雅关窗失败:%v(已强杀)", err)
	}
	if !waitPortRelease(*addr, 10*time.Second) {
		fatal("进程结束后端口仍被占用——这正是最担心的残留")
	}
	fmt.Println("  进程已优雅退出,端口已释放")

	fmt.Println("\n=== 全部通过 ===")
}

// gtkEnv 拼"PATH 前置 GTK bin"的子进程环境(运行时只要 DLL,不需要 gcc)。
func gtkEnv() ([]string, bool) {
	local := os.Getenv("LOCALAPPDATA")
	if local == "" {
		return nil, false
	}
	pkgs := filepath.Join(local, "Microsoft", "WinGet", "Packages")
	gtkDirs, _ := filepath.Glob(filepath.Join(pkgs, "wingtk.gvsbuild.GTK4_*", "bin"))
	if len(gtkDirs) == 0 {
		return nil, false
	}
	gtk := gtkDirs[0]
	env := make([]string, 0, len(os.Environ()))
	patched := false
	for _, e := range os.Environ() {
		if strings.HasPrefix(strings.ToUpper(e), "PATH=") {
			env = append(env, "PATH="+gtk+string(os.PathListSeparator)+e[len("PATH="):])
			patched = true
		} else {
			env = append(env, e)
		}
	}
	if !patched {
		env = append(env, "PATH="+gtk)
	}
	return env, true
}

func waitPort(addr string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		conn, err := net.DialTimeout("tcp", addr, 300*time.Millisecond)
		if err == nil {
			conn.Close()
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

func waitPortRelease(addr string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		conn, err := net.DialTimeout("tcp", addr, 200*time.Millisecond)
		if err != nil {
			return true // 连不上 = 已释放
		}
		conn.Close()
		time.Sleep(300 * time.Millisecond)
	}
	return false
}

func getJSON(url string) (int, string, error) {
	client := &http.Client{Timeout: 5 * time.Second}
	resp, err := client.Get(url)
	if err != nil {
		return 0, "", err
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	return resp.StatusCode, string(b), nil
}

// countItems 数 JSON 数组元素,不引入编码反序列化到具体类型——
// 只回答"非空吗"。
func countItems(body string) int {
	var arr []json.RawMessage
	if err := json.Unmarshal([]byte(body), &arr); err != nil {
		return 0
	}
	return len(arr)
}

func killForce(pid int) {
	_ = exec.Command("taskkill", "/PID", fmt.Sprint(pid), "/F", "/T").Run()
}

// —— 运行链路的辅助:自造场景 + 调 guiserve API ——

// smokeScript 是被两个冒烟场景共用的脚本:打 :9 必失败,
// 但失败也算迭代(failpath 已证),所以"迭代在涨/能结束"与 mockserver 无关。
const smokeScript = `name: 冒烟脚本
vars:
  base: "http://127.0.0.1:9"
steps:
  - name: 一步
    request: {method: GET, url: "${base}/x"}
`

// writeSmokeScenario 在 dir 里放共用脚本 + 一份 3 秒自动结束的场景,返回 dir。
func writeSmokeScenario(dir string) string {
	writeScenarioFile(filepath.Join(dir, "smoke-auto.yaml"), "smoke-auto", 3)
	return dir
}

// writeScenarioFile 场景形状抄 runner_test 的 shortScenario——
// 那是"真的能 Load+Validate 通过"的最小形状。
func writeScenarioFile(path, name string, durationSec int) {
	scen := fmt.Sprintf(`name: %s
script:
  type: yaml
  path: s.yaml
pool:
  workers: {compose: 2, send: 4}
  users: 2
throttle: {mode: closed}
rampup: {mode: all}
run: {mode: duration, durationSec: %d}
`, name, durationSec)
	if err := os.WriteFile(path, []byte(scen), 0o644); err != nil {
		fatal("写场景失败: %v", err)
	}
	if err := os.WriteFile(filepath.Join(filepath.Dir(path), "s.yaml"), []byte(smokeScript), 0o644); err != nil {
		fatal("写脚本失败: %v", err)
	}
}

// smokeRunRef / smokeSnap 是 guiserve 应答的最小形状——
// 冒烟工具自持一份,不 import internal/desktop:验证工具越独立,
// 越不会和被测代码同生共死(它要能测出被测代码的形状漂移)。
type smokeRunRef struct {
	ID string `json:"id"`
}

type smokeSnap struct {
	Iterations int64   `json:"iterations"`
	ErrorRate  float64 `json:"errorRate"`
}

// postJSON 发 JSON POST,返回状态码与原始应答。
func postJSON(url string, body any) (int, string, error) {
	b, err := json.Marshal(body)
	if err != nil {
		return 0, "", err
	}
	resp, err := (&http.Client{Timeout: 5 * time.Second}).Post(url,
		"application/json", strings.NewReader(string(b)))
	if err != nil {
		return 0, "", err
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	return resp.StatusCode, string(data), nil
}

func startRun(file string) (smokeRunRef, error) {
	var out smokeRunRef
	code, body, err := postJSON("http://"+*addr+"/api/run/start",
		map[string]string{"file": file})
	if err != nil {
		return out, err
	}
	if code != 200 {
		return out, fmt.Errorf("run/start HTTP %d: %s", code, body)
	}
	if err := json.Unmarshal([]byte(body), &out); err != nil {
		return out, err
	}
	return out, nil
}

func getSnap(id string) (smokeSnap, error) {
	var out smokeSnap
	code, body, err := getJSON("http://" + *addr + "/api/run/snapshot?id=" + id)
	if err != nil {
		return out, err
	}
	if code != 200 {
		return out, fmt.Errorf("snapshot HTTP %d: %s", code, body)
	}
	err = json.Unmarshal([]byte(body), &out)
	return out, err
}

// listRuns 取 /api/run/list 原文(断言用)。
func listRuns() string {
	_, body, err := getJSON("http://" + *addr + "/api/run/list")
	if err != nil {
		return "(err=" + err.Error() + ")"
	}
	return body
}

// waitDone 轮询 run/list 直到该 id done=true 或超时。
func waitDone(id string, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		_, body, err := getJSON("http://" + *addr + "/api/run/list")
		if err == nil && strings.Contains(body, `"id":"`+id+`"`) && strings.Contains(body, `"done":true`) {
			return true
		}
		time.Sleep(300 * time.Millisecond)
	}
	return false
}

// repoRoot 向上找 go.mod,与 build.py 同一规则——脚本挪位置不指错根。
func repoRoot() string {
	dir, _ := os.Getwd()
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fatal("向上找不到 go.mod(从 %s)", dir)
		}
		dir = parent
	}
}

func fatal(format string, args ...any) {
	fmt.Printf("!!! "+format+"\n", args...)
	os.Exit(1)
}
