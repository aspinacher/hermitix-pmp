// Package checkall 一键跑齐全部守卫。
//
// 从 `tools/dev/check_all.py` 迁来。它的定位是**发布前的统一自证**，
// 不是提交前的快速门禁：本命令不做智能判断（不猜你改了什么都该跑），而是**全跑**。
//
// 为什么用子进程而非进程内调：各守卫模块 import 时会 setup_utf8_env()、做路径探测，
// 混在一个进程里容易互相干扰（stdout 重配、环境变量改写）；子进程隔离也让各自的
// 退出码保持原样。Go 侧天然是独立进程，这条自然成立——但**顺序与汇总口径**要保留。
package checkall

import (
	"fmt"
	"os"
	"os/exec"
	"strings"

	"hermitix/hutil/internal/paths"
)

// guard 一项守卫：标题 + 子命令 + 额外参数。
// 顺序即报告顺序；慢的放后面（e2e 要真起进程，最慢）。
type guard struct {
	title string
	args  []string
	// key 迁移登记用的键。**刻意与 args[0]（子命令名）分开**：
	// 子命令名带连字符（check-lang），登记键用短名（lang）更易读；
	// 两者混同会让 "guard 写了 lang、子命令叫 check-lang" 静默不匹配
	// （实测栽过：跑出来是「未知子命令: lang」，被误报成 fail）。
	key string
}

var guards = []guard{
	{"fat jar 打包契约", []string{"packaging"}, "packaging"},
	{"文档规范（必备文档/死链/导航）", []string{"docs"}, "docs"},
	{"新协议接入要素（九模式基线）", []string{"new-protocol"}, "new-protocol"},
	{"三端契约同步", []string{"check-lang"}, "lang"},
	{"端到端冒烟（真起进程）", []string{"e2e-smoke"}, "e2e-smoke"},
	{"三前端保真度（Go/Rust/nginx 解码一致）", []string{"parity-check"}, "parity-check"},
}

// 三种结果：通过 / 失败 / 本分支不适用。
const (
	pass = "pass"
	fail = "fail"
	skip = "skip"
	// stub 该守卫还没迁到 Go（仍由 Python 版承担）——**不是失败**。
	// 迁移期 Python 与 Go 并存，若把"未迁移"算 fail，check_all 在整段迁移期都红，
	// 很快會被当成噪音（见 exitSkip 的注释）。
	stub = "stub"
)

// mark 结果的展示记号。
var mark = map[string]string{pass: "PASS", fail: "FAIL", skip: "SKIP", stub: "PENDING"}

// exitSkip = 3：约定俗成的「本分支不适用」。
//
// 例如 main 上没有 impl/{go,rust,openresty} 时，契约检查主动返回 3——它说明
// **该去别的分支跑**，不是失败。没有这个约定，main 上跑 check_all 会永远红一项，
// 很快就被当成噪音忽略掉（总是失败的守卫等于没有守卫）。
const exitSkip = 3

// 迁移进度：key = 子命令名；true 表示已在 Go 侧落地。
// **这是唯一一处登记处**——check_all 的报告据此判定 PASS/PENDING，
// 不靠"子进程退出码猜"，避免"没写完的子命令"和"跑失败的守卫"混为一谈。
var ported = map[string]bool{
	"packaging":    true, // 已迁（2026-11-11）
	"docs":         true, // 已迁（2026-11-11）
	"new-protocol": true, // 已迁（2026-11-11）
	"lang":         true, // 已迁（2026-11-11）
	"e2e-smoke":    true, // 已迁（2026-11-11）
	"parity-check": true, // 已迁（2026-11-11）
}

// self 本命令自己的可执行路径：起子进程要用同一个二进制。
func self() string {
	exe, err := os.Executable()
	if err != nil {
		return "hutil"
	}
	return exe
}

// result 一项守卫的结果。移到包级（而非 Run 内）——summarize/report 也要用它，
// 否则判据逻辑只能窝在 Run 里、无法被单测直接喂数据。
type result struct {
	title string
	out   string
}

// Run 入口。
//
// **本命令自己不持并发闸（L4）**：guards 的叶子（packaging/e2e-smoke/…）在各自 Run 里持闸，
// 而 checkall 以**子进程**调它们——自己再持闸就是自死锁（子进程撞在父进程持有的闸上）。
// 闸在叶子层已天然把 checkall 与外部命令互斥（checkall 的每个孩子都要先拿到闸）。
func Run(_ []string) int {
	fmt.Println("== 全量守卫 ==")
	fmt.Println("（仓库无 CI，这些项此前靠人手动跑；本命令把它们串成一次可复现的自证）")

	results := make([]result, 0, len(guards))
	for _, g := range guards {
		results = append(results, result{g.title, runGuard(g)})
	}
	return report(results)
}

// summarize 把一批结果汇总成「通过数 / 退出码 / 各分类标题」。
//
// **抽成纯函数是为了可测**：判据只有一处实现，测试直接喂数据进来，
// 不靠"读源码数 if"或另抄一份计数逻辑（那种测试对真实代码没有约束力——
// 反向注入改坏了 summarize 也测不出来，本会话实测踩过）。
func summarize(results []result) (nPass, exitCode int, failed, skipped, pending []string) {
	for _, r := range results {
		switch r.out {
		case pass:
			nPass++
		case fail:
			failed = append(failed, r.title)
		case skip:
			skipped = append(skipped, r.title)
		case stub:
			pending = append(pending, r.title)
		}
	}

	// 判据**只有一条：有没有真失败**。
	// 不能用"pass 数少于总数"——那会把 skip（本分支不适用）与 pending（待迁移）
	// 误判成失败，整条命令在迁移期/在 main 分支恒红，很快被当成噪音。
	exitCode = 0
	if len(failed) > 0 {
		exitCode = 1
	}
	return nPass, exitCode, failed, skipped, pending
}

// report 打印汇总并返回退出码（薄封装：只负责排版，判据全在 summarize）。
func report(results []result) int {
	nPass, code, failed, skipped, pending := summarize(results)

	fmt.Println("\n== 汇总 ==")
	for _, r := range results {
		fmt.Printf("  %-7s %s\n", mark[r.out], r.title)
	}

	fmt.Printf("\n守卫：%d/%d 通过", nPass, len(results))
	if len(skipped) > 0 {
		fmt.Printf("；跳过 %d 项（本分支不适用）", len(skipped))
	}
	if len(pending) > 0 {
		fmt.Printf("；%d 项待迁移（仍由 Python 版承担，非失败）", len(pending))
	}
	fmt.Println()

	if code != 0 {
		fmt.Println("未通过：" + strings.Join(failed, "、"))
		fmt.Println("（先按上面各段输出的指引处理，再重跑本命令）")
		return 1
	}
	if len(pending) > 0 {
		fmt.Println("已跑项全部通过；待迁移：" + strings.Join(pending, "、"))
		return 0
	}
	fmt.Println("全部守卫通过。")
	return 0
}

// runGuard 跑一项守卫：**未迁移的直接标 PENDING**，不假装在跑。
// 迁移期这套判据避免"没写完"与"跑失败"混为一谈。
func runGuard(g guard) string {
	name := g.key
	if !ported[name] {
		fmt.Printf("\n=== %s ===\n", g.title)
		fmt.Printf("  [PENDING] %s 尚未迁到 Go，仍由 Python 版承担\n", name)
		fmt.Printf("            （Python 版：python -m tools.dev.%s）\n", pyModule(name))
		return stub
	}

	fmt.Printf("\n=== %s ===\n", g.title)
	cmd := exec.Command(self(), g.args...)
	cmd.Dir = paths.Root
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	cmd.Env = os.Environ()

	err := cmd.Run()
	if err == nil {
		return pass
	}
	if ee, ok := err.(*exec.ExitError); ok {
		if code := ee.ExitCode(); code == exitSkip {
			return skip
		}
	}
	// 起不来（二进制缺失 / 路径错）也算 fail，但把原因显出来——
	// 否则"什么都没输出但红了"是另一种难查的形态。
	fmt.Fprintf(os.Stderr, "[checkall] %s 未能执行: %v\n", g.title, err)
	return fail
}

// pyModule 子命令名 → 原 Python 模块名（提示用户去跑哪个）。
func pyModule(name string) string {
	switch name {
	case "packaging":
		return "check_packaging"
	case "docs":
		return "check_docs"
	case "new-protocol":
		return "check_new_protocol"
	case "lang":
		return "check_lang"
	case "e2e-smoke":
		return "e2e_smoke"
	case "parity-check":
		return "parity_check"
	}
	return name
}
