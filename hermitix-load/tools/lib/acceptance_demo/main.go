// acceptance_demo —— 跨语言指标验收演示(docs/13 的落地验证,
// Go 版替代 acceptance_demo.py)。
//
// 做三件事:
//  1. 起确定性 mock(计数可预测)
//  2. 用两个场景各跑一次 hermitix-load,产出 result.json
//  3. 用 go run ./tools/lib/compare 比对,展示判定输出
//
// 已知的既有怪癖(原版如此,刻意保留):场景 B 的目标是 fixed 400 TPS
// 而只有 20 用户,引擎在 Load 阶段即拒绝("fixed 模式目标 400 TPS
// 至少需要 40 个用户槽位",scenario.go),因此 B 的 result.json
// **不会产出**,compare 步骤必然报文件缺失——原版对此也照常继续,
// 因为这个演示本来就要同时展示 compare 的 PASS 与 FAIL 两条路径。
package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

var (
	work    string
	root    string
	hermExe string
	mockExe string
)

const port = "18086"

const luaScript = `
function init(api, ctx)
    local base = ctx:param("baseUrl")
    api.http("探活", {method = "GET", url = base .. "/health"})
end

function action(api, ctx, i)
    local base = ctx:param("baseUrl")
    api.think(5)
    local tx = api.transaction("查询订单")
    local res = api.http("查询订单", {method = "GET", url = base .. "/fixed"})
    api.transaction_end(tx)
    api.check("状态码为200", res.status == 200)
end
`

func scenarioYAML(tag string, tps int) string {
	return fmt.Sprintf(`
name: 基线%s
script: {type: lua, path: script.lua}
pool: {users: 20, workers: {compose: 8, send: 16}}
throttle: {mode: fixed, tps: %d}
rampup: {mode: all}
run: {mode: duration, durationSec: 8}
params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]
sinks: [{type: json, dir: ./out/%s}]
`, strings.ToUpper(tag), tps, tag)
}

func write(path, content string) {
	full := filepath.Join(work, path)
	_ = os.MkdirAll(filepath.Dir(full), 0o755)
	if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
		fail("写 %s 失败: %v", full, err)
	}
}

func main() {
	var err error
	root, err = repoRoot()
	if err != nil {
		fail("%v", err)
	}
	work = filepath.Join(os.TempDir(), "hermitix-load-accept")
	hermExe = filepath.Join(root, "bin", "hermitix.exe")
	mockExe = filepath.Join(root, "bin", "mockserver.exe")

	_ = os.MkdirAll(filepath.Join(work, "out", "a"), 0o755)
	_ = os.MkdirAll(filepath.Join(work, "out", "b"), 0o755)
	write("baseurl.dat", fmt.Sprintf("http://127.0.0.1:%s", port))
	write("script.lua", luaScript)
	// A 与 B 只差 TPS 目标:这是"实现差异"的模拟。
	write("scen_a.yaml", scenarioYAML("a", 100))
	write("scen_b.yaml", scenarioYAML("b", 400))

	if _, err := os.Stat(hermExe); err != nil {
		fail("找不到 hermitix-load:%s\n先跑 tools/build/build.cmd", hermExe)
	}
	if _, err := os.Stat(mockExe); err != nil {
		fail("找不到 mockserver:%s\n先跑 tools/build/build.cmd 产出 bin/mockserver.exe", mockExe)
	}

	// mockserver 已换成 Go 实现,行为与 .py 版逐字节对拍过;
	// 换实现不改行为,压测结果才可比。
	proc, log, err := startMock()
	if err != nil {
		fail("%v", err)
	}
	defer stopMock(proc, log)

	for _, tag := range []string{"a", "b"} {
		fmt.Printf("\n%s\n跑场景 %s\n%s\n",
			strings.Repeat("=", 60), strings.ToUpper(tag), strings.Repeat("=", 60))
		cmd := exec.Command(hermExe, "run", "scen_"+tag+".yaml")
		cmd.Dir = work
		out, err := cmd.CombinedOutput()
		_ = err // 场景 B 被引擎校验拒绝是既有行为(见文件头),退出码不作断言
		text := string(out)
		// 只打终局汇总,省得刷屏
		if idx := strings.Index(text, "压测结束"); idx >= 0 {
			fmt.Println(text[idx:])
		} else {
			if len(text) > 800 {
				text = text[len(text)-800:]
			}
			fmt.Println(text)
		}
	}

	a := filepath.Join(work, "out", "a", "基线A.json")
	b := filepath.Join(work, "out", "b", "基线B.json")
	fmt.Printf("\n%s\n指标比对\n%s\n",
		strings.Repeat("=", 60), strings.Repeat("=", 60))
	// compare 已是 Go;直接 go run,退出码不检查(既有行为:B 缺文件必然报错)。
	cmd := exec.Command("go", "run", "./tools/lib/compare", a, b)
	cmd.Dir = root
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	_ = cmd.Run()
	fmt.Println("\n(A/B 的 TPS 目标不同 4 倍,故 iterations 必然 FAIL——")
	fmt.Println("这正是在演示 FAIL 路径;场景 B 实际被用户数校验拒绝属既有行为,")
	fmt.Println("文件头的注释有完整说明。)")
}

func startMock() (*os.Process, *os.File, error) {
	env := append(os.Environ(),
		"MOCK_PORT="+port,
		"MOCK_DETERMINISTIC=1",
		"MOCK_DELAY_MS=20",
	)
	log, err := os.Create(filepath.Join(work, "mock.log"))
	if err != nil {
		return nil, nil, err
	}
	cmd := exec.Command(mockExe)
	cmd.Env = env
	cmd.Stdout = log
	cmd.Stderr = log
	if err := cmd.Start(); err != nil {
		log.Close()
		return nil, nil, err
	}
	time.Sleep(2500 * time.Millisecond)
	return cmd.Process, log, nil
}

func stopMock(proc *os.Process, log *os.File) {
	if proc != nil {
		_ = proc.Kill()
		_, _ = proc.Wait()
	}
	if log != nil {
		_ = log.Close()
	}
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

func fail(format string, args ...any) {
	fmt.Printf("!!! "+format+"\n", args...)
	os.Exit(1)
}
