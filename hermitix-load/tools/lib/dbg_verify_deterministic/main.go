// dbg_verify_deterministic —— 验证 mock server 确定性模式的价值:
// **计数可预测**,而非 RT 零抖动(Go 版,替代 dbg_verify_deterministic.py)。
//
// 设计前提(docs/13 §2.1):跨语言指标比对要消除的是"不可复现的差异",
// 不是"绝对精度"。负载下的 sleep 抖动无法消除(曾试过单调时钟
// busy-wait 补偿,实测反而更差),但**请求数、错误数、事务数是精确可控的**
// ——这足以支撑验收。
//
// 用法: go run ./tools/lib/dbg_verify_deterministic
package main

import (
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"time"
)

const port = "18087"

var (
	mockExe string
	tmpDir  string
)

func main() {
	root, err := repoRoot()
	if err != nil {
		fmt.Println("!!!", err)
		os.Exit(1)
	}
	mockExe = filepath.Join(root, "bin", "mockserver.exe")
	tmpDir = os.TempDir()

	fmt.Println("=== 确定性模式的价值:固定响应体 + 精确错误率 ===")

	// —— 第一幕:确定性模式(det=1) ——
	proc, log, err := startMock("1", "")
	must(err)
	func() {
		defer stopMock(proc, log)
		get("/fixed") // 预热

		// 断言 1:响应体长度固定(排除序列化差异)。
		lens := map[int]bool{}
		for i := 0; i < 20; i++ {
			_, n := get("/fixed")
			lens[n] = true
		}
		fmt.Printf("1) /fixed 响应体长度集合:%v\n", keysOf(lens))
		if len(lens) != 1 {
			fail("响应体长度应固定")
		}
		for n := range lens {
			fmt.Printf("   -> 固定 %d 字节,PASS\n", n)
		}

		// 断言 2:错误率精确可控(/err/5 = 每 5 个失败 1 个)。
		ok, bad := 0, 0
		for i := 0; i < 25; i++ {
			code, _ := get("/err/5")
			if code == 200 {
				ok++
			}
			if code == 500 {
				bad++
			}
		}
		fmt.Printf("2) /err/5 请求 25 次:200=%d 500=%d\n", ok, bad)
		if bad != 5 {
			fail(fmt.Sprintf("应恰好 5 次失败,实得 %d", bad))
		}
		fmt.Println("   -> 错误率 5/25=20%,精确可控,PASS")

		// 断言 3:错误模式确定(同样的第 N 次请求总是同样结果)。
		seq1 := seqOf("/err/3", 9)
		seq2 := seqOf("/err/3", 9)
		fmt.Printf("3) 两轮 /err/3 的序列:%v\n", seq1)
		fmt.Printf("                      %v\n", seq2)
		if fmt.Sprint(seq1) != fmt.Sprint(seq2) {
			fail("相同位置应得到相同结果")
		}
		fmt.Println("   -> 错误模式可复现,PASS")
	}()

	// —— 第二幕:对照,非确定性模式(随机错误率 20%) ——
	// python 版这里先起了一个 det="0" 的 mock 又立刻杀掉再起随机版,
	// 中间态无观察价值,Go 版直接起随机版(可观察行为等价)。
	fmt.Println("=== 对照:非确定性模式(随机错误率)===")
	proc2, log2, err := startMock("0", "0.2")
	must(err)
	func() {
		defer stopMock(proc2, log2)
		ok, bad := 0, 0
		for i := 0; i < 25; i++ {
			code, _ := get("/order")
			if code == 200 {
				ok++
			}
			if code == 500 {
				bad++
			}
		}
		fmt.Printf("随机 20%% 错误率,25 次里 200=%d 500=%d\n", ok, bad)
		fmt.Println("   -> 每次运行的分布都不同,无法用于精确比对")
	}()

	fmt.Println("结论:确定性模式的确定性在'计数'而非'RT'——")
	fmt.Println("这正是跨语言指标比对需要的(比对请求数/错误数/P50/P95 的分布形态)。")
}

func get(path string) (int, int) {
	resp, err := http.Get("http://127.0.0.1:" + port + path)
	if err != nil {
		return -1, 0
	}
	defer resp.Body.Close()
	n, _ := io.Copy(io.Discard, resp.Body)
	return resp.StatusCode, int(n)
}

func seqOf(path string, n int) []int {
	out := make([]int, 0, n)
	for i := 0; i < n; i++ {
		code, _ := get(path)
		out = append(out, code)
	}
	return out
}

// startMock 起 mockserver;det 非空时设 MOCK_DETERMINISTIC,
// errorRate 非空时设 MOCK_ERROR_RATE。MOCK_DELAY_MS 是两边一致的
// "解析但不使用"死配置,照原样设置以保持环境对齐。
func startMock(det, errorRate string) (*os.Process, *os.File, error) {
	if _, err := os.Stat(mockExe); err != nil {
		return nil, nil, fmt.Errorf("找不到 mockserver:%s\n先跑 tools/build/build.cmd 产出 bin/mockserver.exe", mockExe)
	}
	env := append(os.Environ(),
		"MOCK_PORT="+port,
		"MOCK_DETERMINISTIC="+det,
		"MOCK_DELAY_MS=20",
		"MOCK_SLOW_MS=20",
	)
	if errorRate != "" {
		env = append(env, "MOCK_ERROR_RATE="+errorRate)
	}
	logName := "mockdet_rand.log"
	if det == "1" {
		logName = "mockdet_1.log"
	}
	log, err := os.Create(filepath.Join(tmpDir, logName))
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

func keysOf(m map[int]bool) []int {
	out := make([]int, 0, len(m))
	for k := range m {
		out = append(out, k)
	}
	return out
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

func fail(msg string) {
	fmt.Println("!!! " + msg)
	os.Exit(1)
}

func must(err error) {
	if err != nil {
		fmt.Println("!!! " + err.Error())
		os.Exit(1)
	}
}
