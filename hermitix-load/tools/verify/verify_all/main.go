// verify_all —— 一键跑完所有**真机验证**脚本。
//
// 与 tools/build/test.cmd（单测）的分工：
//
//	test.cmd    单测（快、无外部依赖、CI 可跑）
//	verify_all  真机验证（慢、要起服务/编 DLL、验的是"跑起来是什么样"）
//
// 为什么要这一个入口：真机验证脚本是几天里一个个加的（tray / sinks /
// handles / plugin / examples），每个都有自己的前置条件（mockserver 起着、
// bin/ 里有 exe、有 gcc）。散着的结果是**没人记得跑**——
// 而它们各自都曾查出真问题，漏跑的那一次就可能让一个 bug 活到用户面前。
//
// 前置条件（缺了会明确告诉你缺什么，而不是半个钟头后报个看不懂的错）：
//
//  1. bin/hermitix.exe 存在        → 没有就提示 tools\build\build.cmd
//  2. bin/mockserver.exe 可用       → 脚本自动起（Go 实现），端口 18080
//  3. gcc（仅插件那条要）            → verify_plugin_example 自己去 WinGet 下翻
//
// 用法：
//
//	go run ./tools/verify/verify_all              # 全跑
//	go run ./tools/verify/verify_all sinks tray   # 只跑指定的
//	go run ./tools/verify/verify_all --list       # 看有哪些、各要多久
package main

import (
	"errors"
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

const mockPort = 18080

// 每条的名字、子工具目录、要不要 mockserver、大致耗时（给用户一个预期）。
// 子工具用 go run ./tools/verify/<dir> 调——与 py 版 subprocess 逐个调 .py 同构。
//
// examples 也要 mockserver：它跑的 scenario.yaml 打 127.0.0.1:18080。
// 曾经这里标的是 False，于是它永远报"有错误"、把判断推给人——
// 而那句"需人工确认是不是 mockserver 没开"每次都要人看一眼。
// 标成 True 之后 verify_all 自己起，这条就能真的判全绿。
type suite struct {
	name     string
	dir      string // tools/verify/ 下的子目录名
	needMock bool
	cost     string
}

var suites = []suite{
	{"tray", "verify_tray", false, "约 10 秒"},
	{"examples", "verify_examples", true, "约 1 分钟（要跑多个场景）"},
	{"handles", "verify_handles", false, "约 20 秒"},
	{"plugin", "verify_plugin_example", false, "约 30 秒（要现场编 DLL）"},
	// 失败路径：examples/ 下唯一必然失败的场景。它守的是一个具体的回归——
	// 错误率曾是 200.00%（分子数了错误条目而非失败迭代）。
	{"failpath", "verify_failpath", false, "约 5 秒"},
	// 两版报表逐字节比对：Go 生成基准、Java 生成对照。
	// 报表格式本身也是契约——差一个空格，diff 就把整份报告报成"全不同"。
	{"reportparity", "verify_report_parity", false, "约 10 秒（要 go run + javac）"},
	// 两版指标比对（阶段 3 核心验收）：要 mockserver(两边都打它)、
	// 要 JDK(java.exe)与 bin/demo.jar。缺 bin/demo.jar 时 subcommand
	// 自己报"先跑 java jar 命令"——与缺 exe 同等对待。
	{"parityrun", "verify_parity_run", true, "约 30 秒（Go/Java 两版各跑一次）"},
	{"sinks", "verify_sinks", true, "约 40 秒"},
}

func main() {
	root := repoRoot()
	bin := filepath.Join(root, "bin", "hermitix.exe")

	var args []string
	for _, a := range os.Args[1:] {
		if !strings.HasPrefix(a, "-") {
			args = append(args, a)
		}
	}
	if hasFlag("--list") {
		fmt.Println("可用的真机验证：")
		for _, s := range suites {
			need := ""
			if s.needMock {
				need = "（需 mockserver）"
			}
			fmt.Printf("  %-10s %s%s\n", s.name, s.cost, need)
		}
		os.Exit(0)
	}

	if !exists(bin) {
		fmt.Printf("!!! 找不到 %s\n", bin)
		fmt.Println("    先跑 tools\\build\\build.cmd")
		os.Exit(1)
	}

	picked := suites
	if len(args) > 0 {
		byName := map[string]suite{}
		for _, s := range suites {
			byName[s.name] = s
		}
		for _, a := range args {
			if _, ok := byName[a]; !ok {
				fmt.Printf("!!! 未知的验证项: %s\n", a)
				names := make([]string, 0, len(suites))
				for _, s := range suites {
					names = append(names, s.name)
				}
				fmt.Printf("    可用的: %s\n", strings.Join(names, ", "))
				os.Exit(1)
			}
		}
		picked = nil
		for _, a := range args {
			picked = append(picked, byName[a]) // 按用户给的顺序跑
		}
	}

	// mockserver 只有标了 needMock 的条目要；没有条目需要就不起（省一个后台进程）。
	needMock := false
	for _, s := range picked {
		if s.needMock {
			needMock = true
		}
	}
	var mockProc *exec.Cmd
	if needMock && !mockRunning() {
		fmt.Printf("=== 起 mockserver（%d）===\n", mockPort)
		mp, err := startMock(root)
		if err != nil {
			// 起不来就别让需要靶子的验证项跑成一片假红：这里直接拦下。
			fmt.Println(err)
			fmt.Println("!!! mockserver 起不来，需要 mockserver 的验证项无法执行")
			os.Exit(1)
		}
		mockProc = mp
	}

	type result struct {
		name, verdict, cost string
	}
	var results []result
	for _, s := range picked {
		mainGo := filepath.Join(root, "tools", "verify", s.dir, "main.go")
		if !exists(mainGo) {
			results = append(results, result{s.name, "缺脚本", s.dir})
			continue
		}
		fmt.Println("\n" + strings.Repeat("=", 62))
		fmt.Printf("=== %s（%s）\n", s.name, s.cost)
		fmt.Println(strings.Repeat("=", 62))
		t0 := time.Now()
		child := exec.Command(findGo(), "run", "./tools/verify/"+s.dir)
		child.Dir = root
		// examples 那条要 --require-mock：这里既然已经保证了 mock 在跑，
		// 就不该再把"有错误"推给人工判断。缺了这个 flag 时那条会永远
		// 报"需人工确认"，而汇总里只显示"失败(1)"——一个看不出原因的红。
		if s.name == "examples" {
			child.Args = append(child.Args, "--require-mock")
		}
		child.Env = append(os.Environ(), "GOTOOLCHAIN=local")
		child.Stdout = os.Stdout
		child.Stderr = os.Stderr
		rc := 0
		if err := child.Run(); err != nil {
			rc = exitCodeOf(err)
		}
		dt := time.Since(t0)
		verdict := "通过"
		if rc != 0 {
			verdict = fmt.Sprintf("失败(%d)", rc)
		}
		results = append(results, result{s.name, verdict, fmt.Sprintf("%.0fs", dt.Seconds())})
	}

	// 收摊：只杀自己起的那个
	if mockProc != nil {
		_ = mockProc.Process.Kill()
		done := make(chan struct{})
		go func() { _, _ = mockProc.Process.Wait(); close(done) }()
		select {
		case <-done:
		case <-time.After(5 * time.Second):
		}
	}

	fmt.Println("\n" + strings.Repeat("=", 62))
	fmt.Println("=== 汇总 ===")
	bad := 0
	for _, r := range results {
		mark := "✗"
		if r.verdict == "通过" {
			mark = "✓"
		}
		fmt.Printf("%s %-10s %-10s %s\n", mark, r.name, r.verdict, r.cost)
		if r.verdict != "通过" {
			bad++
		}
	}
	if bad > 0 {
		fmt.Printf("\n!!! %d 项失败\n", bad)
		os.Exit(1)
	}
	fmt.Println("\n全部真机验证通过。")
}

// startMock 起 mockserver 并预热。预热不能省：端口一通就跑第一阶段压测，
// 会撞上一个**还没热的**服务器（旧 Python 版第一次要现 import、现建
// socket），5200 TPS 打过去就是一片 transport_error。实测：冷启动跑
// examples 必红（错误率 0.x%），mock 跑热之后同一条全绿。
// 这不是示例烂，是校验脚本自己的时序问题。Go 版没有 import 开销，
// 预热保留——它还顺带验了 /health 真的通，成本一秒，值得。
func startMock(root string) (*exec.Cmd, error) {
	if mockRunning() {
		return nil, nil // 已经在跑就别再起一个抢端口
	}
	mockExe := filepath.Join(root, "bin", "mockserver.exe")
	if !exists(mockExe) {
		return nil, fmt.Errorf("!!! 找不到 mockserver: %s\n    先跑 tools\\build\\build.cmd 产出 bin/mockserver.exe", mockExe)
	}
	p := exec.Command(mockExe)
	if err := p.Start(); err != nil {
		return nil, err
	}
	for i := 0; i < 40; i++ {
		if mockRunning() {
			warmUp()
			return p, nil
		}
		time.Sleep(250 * time.Millisecond)
	}
	// 10 秒还没通也把进程交回去：后面需要 mock 的项自然会红，
	// 错误信息里已经写明 exe 在哪，别在这里替子项下结论（与 py 版一致）。
	return p, nil
}

// warmUp 发几个请求把 mock 跑热，再等一小会儿让它的循环稳定下来。
func warmUp() {
	client := &http.Client{Timeout: 3 * time.Second}
	for i := 0; i < 3; i++ {
		resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d/health", mockPort))
		if err != nil {
			return // 热不起来就算了，不因此让整个校验失败
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		_ = resp.Body.Close()
	}
	time.Sleep(1 * time.Second)
}

func mockRunning() bool {
	conn, err := net.DialTimeout("tcp",
		fmt.Sprintf("127.0.0.1:%d", mockPort), 300*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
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

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

// findGo 找 go.exe：与 tools/build/build.cmd 同一张候选表，
// PATH 里没有（Git Bash 默认如此）也能定位。找不到只能放弃——
// 子验证项全靠 go run 起来。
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
		fmt.Println("!!! 找不到 go.exe，无法 go run 子验证项")
		os.Exit(1)
	}
	return p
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
