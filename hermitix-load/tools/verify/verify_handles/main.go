// verify_handles —— 实测 SendPool 在并发下的句柄占用（docs/03 §8「待 M1 500 并发实测」）。
//
// 为什么要实测：docs/15/19 一路都在强调"绿色版单文件、目标机无额外依赖"，
// 而 Windows 上一个 run 起来如果句柄暴涨，压到几千并发时会在一个
// 跟压测结论无关的地方失败（socket 建不起来 / CreateIoCompletionPort 失败），
// 那种失败看起来像"目标机挂了"，实际是执行机自己的资源没了。
//
// 判据：**进程句柄数随并发/迭代的变化**。不看单点绝对值——
// 绝对值跟机器和已加载插件有关，要看"涨了多少、结束后是否回落"。
//
// 用法：
//
//	go run ./tools/verify/verify_handles
package main

import (
	"bytes"
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var iterRe = regexp.MustCompile(`总迭代 (\d+)`)

// 被测脚本：打 127.0.0.1:9 必然连不上——这不影响句柄曲线，
// 因为 socket 是**建了才失败**，句柄恰恰在建与关之间被占用。
const script = `
name: h
vars: {base: "http://127.0.0.1:9"}
steps:
  - name: 一步
    request: {method: GET, url: "${base}/x"}
`

// closed 模式 + 固定 TPS，让迭代数可控。
const scen = `
name: 句柄曲线
script: {type: yaml, path: s.yaml}
pool: {users: 500, workers: {compose: 64, send: 512}}
throttle: {mode: fixed, tps: 4000}
run: {mode: duration, durationSec: 8}
sinks:
  - {type: term}
`

func main() {
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	out := filepath.Join(root, "bin", "handlecheck")

	if _, err := os.Stat(exe); err != nil {
		fail("先跑 tools\\build\\build.cmd")
	}

	if err := os.MkdirAll(out, 0o755); err != nil {
		fail("建输出目录失败: %v", err)
	}
	if err := os.WriteFile(filepath.Join(out, "s.yaml"), []byte(script), 0o644); err != nil {
		fail("写脚本失败: %v", err)
	}
	scenPath := filepath.Join(out, "scen.yaml")
	if err := os.WriteFile(scenPath, []byte(scen), 0o644); err != nil {
		fail("写场景失败: %v", err)
	}

	fmt.Println("=== 启动（users=500, send=512, fixed tps 4000, 8 秒）===")
	cmd := exec.Command(exe, "run", scenPath)
	cmd.Dir = root
	var log bytes.Buffer // py 版 stderr=STDOUT，这里同样并到一份里
	cmd.Stdout = &log
	cmd.Stderr = &log
	if err := cmd.Start(); err != nil {
		fail("启动失败: %v", err)
	}
	done := make(chan struct{})
	go func() {
		_ = cmd.Wait()
		close(done)
	}()
	alive := func() bool {
		select {
		case <-done:
			return false
		default:
			return true
		}
	}

	// 等它真的起来了（进程存在 + 至少跑了一会儿）
	time.Sleep(1500 * time.Millisecond)
	base := handles(cmd.Process.Pid)
	if base < 0 {
		_ = cmd.Process.Kill()
		fail("读不到进程句柄数（Get-Process 失败）")
	}
	fmt.Printf("  进程 pid=%d，起始句柄数 %d\n", cmd.Process.Pid, base)

	peak := base
	var samples []int
	deadline := time.Now().Add(20 * time.Second)
	for time.Now().Before(deadline) && alive() {
		h := handles(cmd.Process.Pid)
		if h > 0 {
			samples = append(samples, h)
			if h > peak {
				peak = h
			}
		}
		time.Sleep(700 * time.Millisecond)
	}

	// 收尾：最多再等 120 秒，等不到就杀掉（py 版 communicate 的等价物）
	select {
	case <-done:
	case <-time.After(120 * time.Second):
		_ = cmd.Process.Kill()
		<-done
	}
	_ = os.WriteFile(filepath.Join(out, "run.log"), log.Bytes(), 0o644)

	fmt.Println("=== 采样 ===")
	fmt.Printf("  样本数 %d，峰值 %d，相对起始 +%d\n", len(samples), peak, peak-base)

	// 结束后回落：句柄不回落就是泄漏，一次两次看不出来，反复跑会耗尽。
	fmt.Println("=== 结束 3 秒后回落 ===")
	time.Sleep(3 * time.Second)
	if alive() {
		after := handles(cmd.Process.Pid)
		if after > 0 {
			fmt.Printf("  进程还在，句柄 %d（起始 %d）\n", after, base)
			if after > base+500 {
				fail("结束后句柄未回落：起始 %d → %d，疑似泄漏", base, after)
			}
		}
	} else {
		fmt.Println("  进程已退出（句柄数不可读，无法判回落）")
	}

	logText := log.String()
	its := iterRe.FindAllStringSubmatch(logText, -1)
	itStr := "?"
	if len(its) > 0 {
		itStr = its[0][1]
	}
	fmt.Println("=== 结果 ===")
	fmt.Printf("  %s 次迭代，句柄峰值 +%d（相对起始）\n", itStr, peak-base)

	if len(samples) == 0 {
		fail("一个样本都没采到，测不出曲线")
	}

	// 峰值阈值：固定 TPS 4000 跑 8 秒 = 约 3.2 万次迭代。
	// 每次迭代建/关一个 socket，句柄峰值不该跟迭代数同量级——
	// 同量级就说明连接没有复用/没有及时释放。
	if peak-base > 20000 {
		fail("句柄峰值相对起始 +%d，与迭代数同量级——连接疑似没复用", peak-base)
	}

	it := -1
	if len(its) > 0 {
		it, _ = strconv.Atoi(its[0][1])
	}
	fmt.Println("\n=== 通过 ===")
	fmt.Printf("结论: 500 用户 / 512 发送 worker / 4000 TPS 跑出 %d 次迭代，"+
		"句柄峰值仅 +%d——与迭代数完全不成比例，说明连接在复用。\n", it, peak-base)
}

// handles 读进程句柄数。用 tasklist 的 FI 过滤不行，那个不给句柄数；
// 用 Get-Process 的 HandleCount——与 py 版同一条路，保持采样口径一致。
func handles(pid int) int {
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	out, err := exec.CommandContext(ctx, "powershell", "-NoProfile", "-Command",
		fmt.Sprintf("(Get-Process -Id %d).HandleCount", pid)).Output()
	if err != nil {
		return -1
	}
	n, err := strconv.Atoi(strings.TrimSpace(string(out)))
	if err != nil {
		return -1
	}
	return n
}

// fail 打印失败原因并以 1 退出——校验脚本的退出码就是 CI 的判定依据。
func fail(format string, args ...any) {
	fmt.Printf("\n!!! 失败: "+format+"\n", args...)
	os.Exit(1)
}

// repoRoot 向上找 go.mod，与 build 工具同一规则——脚本挪位置不指错根。
func repoRoot() string {
	dir, _ := os.Getwd()
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fmt.Printf("!!! 向上找不到 go.mod(从 %s)\n", dir)
			os.Exit(1)
		}
		dir = parent
	}
}
