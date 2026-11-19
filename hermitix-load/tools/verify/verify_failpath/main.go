// verify_failpath —— 验失败路径示例：examples/ 下唯一一个**必然失败**的场景。
//
// 为什么要单独验：其它示例全部打 mockserver，也就是全是挑过的成功路径。
// 于是"每轮都失败"这条最常见真实场景从没被跑过，
// 而 internal/metrics.ErrorRate 的量纲错误（算出 200.00%）
// 正是只在那时显形。本脚本就是那条教训的固化。
//
// 判据全是行为，不只看退出码：
//
//	迭代 > 0        每轮跑完即算一次迭代，与成功失败无关
//	错误率恰为 1.0  一个不可能再高的上限；>1 就是公式错了（本项目的旧 bug）
//	两类错误分开    transport_error 与 check_failed 各归各
//	退出码为 1      SLA 未达成必须让 CI 能拦住
//
// 用法：
//
//	go run ./tools/verify/verify_failpath
package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

var (
	iterRe   = regexp.MustCompile(`总迭代 (\d+)`)
	rateRe   = regexp.MustCompile(`总错误率 ([\d.]+)%`)
	kindRe   = regexp.MustCompile(`\n\s+(\w+)\s+(\d+)`)
	slacLine = "未达成"
)

func main() {
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	scen := filepath.Join(root, "examples", "yaml", "scen-failpath.yaml")

	if _, err := os.Stat(exe); err != nil {
		fail("先跑 tools\\build\\build.cmd")
	}

	fmt.Println("=== 跑失败路径示例（目标 127.0.0.1:9 必然连不上）===")
	log, rc := runEngine(exe, scen, root, 90*time.Second)
	_ = rc // 退出码在下面"SLA 与退出码"那步单独断言，这里先只看报表数字

	it := grab(log, iterRe)
	er := grab(log, rateRe)
	fmt.Printf("  迭代=%s 错误率=%s%%\n", orDash(it), orDash(er))

	if it == "" {
		fail("失败也要有迭代——每轮跑完即一次迭代")
	}
	n, _ := strconv.Atoi(it)
	if n <= 0 {
		fail("失败也要有迭代——每轮跑完即一次迭代")
	}
	if er == "" {
		fail("读不到错误率")
	}
	rate, _ := strconv.ParseFloat(er, 64)

	// 这条是本脚本存在的理由：错误率不得越界。
	if rate > 100.0 {
		fail("错误率 %.2f%% 超过 100%%——分子分母量纲错了"+
			"（本项目出现过：分子数了错误条目而非失败迭代）", rate)
	}
	if rate != 100.0 {
		fail("全失败的场景错误率应恰为 100.00%%，实得 %.2f%%", rate)
	}

	// 两类错误必须分开：排查时"网络问题"与"断言写错"分属不同修法。
	// dict(findall) 语义：同名类目以**最后一次**出现为准。
	kinds := map[string]int{}
	for _, m := range kindRe.FindAllStringSubmatch(log, -1) {
		v, err := strconv.Atoi(m[2])
		if err != nil {
			continue
		}
		kinds[m[1]] = v
	}
	fmt.Printf("  错误分类: %s\n", kindMapString(kinds))
	tr, okTr := kinds["transport_error"]
	cf, okCf := kinds["check_failed"]
	if !okTr {
		fail("连接失败应归 transport_error")
	}
	if !okCf {
		fail("检查点失败应独立归 check_failed（不计入 error 率）")
	}
	if cf > tr {
		fail("check_failed 多于 transport_error，分类口径可疑")
	}

	// 检查点失败不推高错误率：每轮一条 transport + 一条 check，
	// 若按条目算会是 200%。这里已经由上面那个 ==100 断言兜住，
	// 再显式钉一次数量关系，便于失败时看出是哪一类串了。
	if tr+cf > 2*n {
		fail("错误条目数不该超过迭代数的两倍，实得 %d+%d / %d 轮", tr, cf, n)
	}

	fmt.Println("=== SLA 与退出码 ===")
	if !strings.Contains(log, slacLine) {
		fail("这条必然失败的 SLA 应判未达成")
	}
	if rc != 1 {
		fail("SLA 未达成应以退出码 1 结束（CI 要能拦住），实得 %d", rc)
	}
	fmt.Println("  SLA 未达成、退出码 1 ✓")

	fmt.Println("\n=== 失败路径示例通过 ===")
	fmt.Println("结论: 迭代照计、错误率恰 100%（未越界）、传输与检查点分类分开、" +
		"退出码 1 可被 CI 拦住")
}

// runEngine 跑一次引擎，返回(合并日志, 退出码)；超时按失败处理直接退出。
func runEngine(exe, scen, root string, timeout time.Duration) (string, int) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, exe, "run", scen)
	cmd.Dir = root
	var stdout, stderr strings.Builder
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	err := cmd.Run()
	if ctx.Err() == context.DeadlineExceeded {
		fail("场景 %d 秒内没跑完，先看引擎是不是卡住了", int(timeout.Seconds()))
	}
	rc := 0
	if err != nil {
		rc = exitCodeOf(err)
	}
	return stdout.String() + stderr.String(), rc
}

func grab(log string, re *regexp.Regexp) string {
	if m := re.FindStringSubmatch(log); m != nil {
		return m[1]
	}
	return ""
}

func orDash(s string) string {
	if s == "" {
		return "-"
	}
	return s
}

// kindMapString 按 key 排序打印，输出稳定（py 的 dict 打印顺序随插入序，
// 这里改成字典序只为可对比，内容一致）。
func kindMapString(kinds map[string]int) string {
	keys := make([]string, 0, len(kinds))
	for k := range kinds {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	parts := make([]string, 0, len(keys))
	for _, k := range keys {
		parts = append(parts, fmt.Sprintf("%s: %d", k, kinds[k]))
	}
	return "map[" + strings.Join(parts, " ") + "]"
}

func exitCodeOf(err error) int {
	var ee *exec.ExitError
	if errors.As(err, &ee) {
		return ee.ExitCode()
	}
	return -1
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
