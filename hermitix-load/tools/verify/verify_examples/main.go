// verify_examples —— 把 examples/ 下每个场景真跑一遍，看有没有"照抄就失败"的。
//
// 起因：examples/go 教的是已被拒绝的 `-o`（b1e4b2e）。一处腐烂说明不能
// 假设其它示例是好的——示例不在测试里跑，腐烂了没人知道，
// 而用户第一次尝试就失败。
//
// 判据分三档，都不看"退出码"：
//
//	全绿      迭代 > 0 且错误率 0%
//	部分失败  能起压测、有迭代，但错误率 > 0（目标没起/mockserver 没开）
//	不可用    加载期就失败（脚本路径错、字段错、引用不存在的文件）
//
// 用法：
//
//	go run ./tools/verify/verify_examples                # 默认宽松
//	go run ./tools/verify/verify_examples --require-mock # mock 必须在跑，此时「有错误」= 真问题
package main

import (
	"context"
	"flag"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

var strictMock = flag.Bool("require-mock", false,
	"确认 mockserver 在 18080 上跑；给了它，「有错误」就不能再推给人工判断")

// 只列**场景**（有 pool/throttle/run 的）。登录脚本（login-query.yaml）、
// CSV 脚本（csv-demo.yaml）是 script.path 的指向对象，不是场景——直接 run
// 会报"lua 模式必须指定 script.path"，那不是示例烂了，是喂错了。
// 它们经 scen-csv.yaml / scenario.yaml 间接被跑到。
//
// 打 127.0.0.1:18080 的需要 mockserver 先起来；没起时"连接失败"是预期，
// 不作为示例腐烂的证据。但仍要验"能加载、能起压测"。
// lua/scenario.yaml 此前从没被验过，而它真有毛病：50 用户撞单线程 mock，
// 每次启动期都吐十几个 init_failed。已降到 8 用户，现在 0.00%。
//
// 没加进来的与为什么：
//
//	lua/scenario-browser.yaml  60 秒，跑一次太慢；手工验过（28925 迭代 / 0%）
//	lua/scenario-tdm.yaml      打 tdm.internal:9090，本机必然连不上，
//	                           它的价值在演示配置而非跑通（见 docs/19）
//	go/scenario.yaml           要先 `script build` 出专属二进制，
//	                           由 regress_all 单独覆盖（那才是它的验收路径）
var scenarios = []string{
	"examples/yaml/scenario.yaml",
	"examples/yaml/scen-csv.yaml",
	"examples/yaml/scen-j4.yaml",
	"examples/yaml/scen-j4-lua.yaml",
	"examples/plugin/scenario.yaml",
	"examples/lua/scenario.yaml",
}

// 与报表输出对齐的三条正则：错误行、总迭代、错误率（取**最后一个**，终局口径）。
var (
	errLineRe = regexp.MustCompile(`\[错误\] ([^\n]+)`)
	iterRe    = regexp.MustCompile(`总迭代 (\d+)`)
	rateRe    = regexp.MustCompile(`错误率 ([\d.]+)%`)
)

const mockPort = "127.0.0.1:18080"

// verdicts 里的坏档位：这些是"用户照抄会失败"，必须红。
var badVerdicts = map[string]bool{
	"不可用": true, "零迭代": true, "无迭代数": true, "不存在": true, "超时": true,
}

type row struct {
	rel     string
	verdict string
	detail  string
}

func main() {
	flag.Parse()
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	out := filepath.Join(root, "bin", "examplecheck")

	if _, err := os.Stat(exe); err != nil {
		fail("找不到 %s，先跑 tools\\build\\build.cmd", exe)
	}

	// --require-mock：确认 mockserver 在跑，没有就直接失败。
	// 默认不强制：这份脚本也要能在"没起 mock"的机器上单独跑
	//（至少能查出"示例加载不了"那类真腐烂）。但一旦强制，
	// "有错误"就不能再推给人工判断——那等于把工具的活儿留给人。
	if *strictMock && !mockUp() {
		fail("--require-mock 给了，但 %s 上没有 mockserver；"+
			"先跑 tools\\build\\build.cmd 产出 bin/mockserver.exe，或让 verify_all 代为起", mockPort)
	}

	if err := os.MkdirAll(out, 0o755); err != nil {
		fail("建输出目录失败: %v", err)
	}
	fmt.Println("=== 逐个跑 examples/ 下的场景 ===")
	if *strictMock {
		fmt.Printf("（已确认 mockserver 在 18080——此时「有错误」= 示例真有问题）\n\n")
	} else {
		fmt.Printf("（未确认 mockserver，打 18080 的报连接失败属「部分失败」，" +
			"不代表示例烂；加 --require-mock 可改成硬失败）\n\n")
	}

	var rows []row
	for _, rel := range scenarios {
		p := filepath.Join(root, filepath.FromSlash(rel))
		if _, err := os.Stat(p); err != nil {
			rows = append(rows, row{rel, "不存在", ""})
			fmt.Printf("%-42s 不存在\n", rel)
			continue
		}

		log := runOne(exe, rel, root)
		_ = os.WriteFile(filepath.Join(out, strings.ReplaceAll(rel, "/", "_")+".log"),
			[]byte(log), 0o644)

		verdict, detail := classify(log)
		rows = append(rows, row{rel, verdict, detail})
		mark := map[string]string{"全绿": "✓", "有错误": "△", "不可用": "✗"}[verdict]
		if mark == "" {
			mark = "?"
		}
		fmt.Printf("%s %-42s %-6s %s\n", mark, rel, verdict, detail)
	}

	fmt.Println("\n=== 汇总 ===")
	// 按档位计数；同数的按首次出现顺序排，输出稳定可对比
	var order []string
	counts := map[string]int{}
	for _, r := range rows {
		if counts[r.verdict] == 0 {
			order = append(order, r.verdict)
		}
		counts[r.verdict]++
	}
	sort.SliceStable(order, func(i, j int) bool { return counts[order[i]] > counts[order[j]] })
	for _, k := range order {
		fmt.Printf("  %s: %d\n", k, counts[k])
	}

	var bad []string
	for _, r := range rows {
		if badVerdicts[r.verdict] {
			bad = append(bad, r.rel)
		}
	}
	if len(bad) > 0 {
		fmt.Printf("\n!!! %d 个示例不可用（用户照抄会失败）：\n", len(bad))
		for _, r := range bad {
			fmt.Println("   ", r)
		}
		os.Exit(1)
	}

	var partial []string
	for _, r := range rows {
		if r.verdict == "有错误" {
			partial = append(partial, r.rel)
		}
	}
	if len(partial) > 0 {
		if *strictMock {
			// mock 已确认在跑，此时"有错误"就是示例真有问题，
			// 不该再把它推给人判断——那正是这个工具一直在做的事。
			fmt.Printf("\n!!! %d 个示例有错误（mockserver 已确认在跑，\n", len(partial))
			fmt.Println("    所以不是目标没起，是示例/脚本本身的问题）：")
			for _, r := range partial {
				fmt.Println("   ", r)
			}
			os.Exit(1)
		}
		fmt.Printf("\n%d 个是「有错误」，需人工确认是不是 mockserver 没开导致的：\n", len(partial))
		for _, r := range partial {
			fmt.Println("   ", r)
		}
	}
	fmt.Println("\n所有示例至少都能加载并跑起来。")
}

// runOne 跑一个场景，60 秒超时（多数几秒就完），stdout+stderr 拼成一份日志。
func runOne(exe, rel, root string) string {
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, exe, "run", rel)
	cmd.Dir = root
	var stdout, stderr strings.Builder
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil && ctx.Err() == context.DeadlineExceeded {
		return "超时"
	}
	return stdout.String() + stderr.String()
}

// classify 只认日志里的**行为证据**，不认退出码——退出码那点信息不够定位。
func classify(log string) (verdict, detail string) {
	// "启动:"与"[错误]"同时出现 = 加载期就死；单独"执行失败"同理。
	if strings.Contains(log, "执行失败") ||
		(strings.Contains(log, "启动:") && strings.Contains(log, "[错误]")) {
		if m := errLineRe.FindStringSubmatch(log); m != nil {
			return "不可用", m[1]
		}
		return "不可用", tail(log, 300)
	}

	its := iterRe.FindAllStringSubmatch(log, -1)
	if len(its) == 0 {
		return "无迭代数", tail(log, 300)
	}
	n, _ := strconv.Atoi(its[len(its)-1][1])
	rate := -1.0
	if ers := rateRe.FindAllStringSubmatch(log, -1); len(ers) > 0 {
		rate, _ = strconv.ParseFloat(ers[len(ers)-1][1], 64)
	}
	if n <= 0 {
		return "零迭代", tail(log, 300)
	}
	if rate > 0 {
		return "有错误", fmt.Sprintf("迭代 %d、错误率 %.2f%%", n, rate)
	}
	return "全绿", fmt.Sprintf("迭代 %d、错误率 %.2f%%", n, rate)
}

// mockUp mockserver 在不在 18080。
func mockUp() bool {
	conn, err := net.DialTimeout("tcp", mockPort, 300*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

// tail 取最后 n 个**字符**（按 rune 切，避免把中文切出乱码）。
func tail(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[len(r)-n:])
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
