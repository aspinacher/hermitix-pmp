// Package e2elangstub Go 与 Rust 两个挡板实现的**端到端一致性**冒烟。
//
// 从 `tools/dev/e2e_lang_stub.py` 迁来。
//
// 做什么：把 `impl/testdata/lua-fixture` 下的夹具打成交易组 zip，分别喂给 Go 版
// 与 Rust 版的真进程，**同一个入参下断言两侧响应"解码后"一致**（HTTP 用 canonical：
// 先 json 解析再按排序键重序列化，故转义/键序被整平——见《多语言重构/02》§9）。
//
// 三类模式都覆盖：
//   - httpServer：字面量路由 / POST 回显 / 模板+查询串 / UTF-8 路径参数 /
//     `_common` 公共库 / 404 形状 / 声明式一族
//   - mqServer：STOMP CONNECT / SEND(reply-to) 请求应答 / 未匹配 ERROR
//   - tcpServer：fixed-header（按 cmdId 路由）/ iso8583 域级
//
// 为什么要有它：两个实现是并行写的，最容易在「行为对等的隐性面」（404 形状、
// 保留头跳过、路径参数解码、UTF-8、ISO8583 域定界）上出现只有一边对的情况——
// 单元测试各测各的抓不到，只有把两个真进程放一起比才抓得到。
//
// ## 在 main 上的行为：夹具不在 → exit 1 并指出路径
//
// `impl/testdata/lua-fixture` 随三条语言实现一起在 `preview/multi-lang` 分支。
// Python 版在 main 上跑会打印「✗ 找不到夹具目录: <路径>」并 exit 1；
// 本实现保持同一口径（同一文案、同一退出码），并**补一句切分支的指引**。
package e2elangstub

import (
	"fmt"
	"os"
	"path/filepath"
)

// ALL_MODES 全部五种模式（Python 版的 ALL_MODES 顺序）。
var allModes = []string{"httpServer", "mqServer", "tcpServer", "proxyServer", "jobServer"}

// previewBranch 三条语言实现与夹具所在分支。
const previewBranch = "preview/multi-lang"

// fixtureDir impl/testdata/lua-fixture。
func fixtureDir() string {
	return filepath.Join("impl", "testdata", "lua-fixture")
}

// requireFixture 夹具目录不在时指出路径 + 切分支指引，返回 false（调用方 exit 1）。
//
// 文案与 Python 版对齐（首行逐字相同），第二行是**补的指引**：
// Python 版只说"找不到夹具目录"，用户还得自己想到要切分支。
func requireFixture() bool {
	dir := fixtureDir()
	if fi, err := os.Stat(dir); err == nil && fi.IsDir() {
		return true
	}
	abs, _ := filepath.Abs(dir)
	fmt.Fprintf(os.Stderr, "✗ 找不到夹具目录: %s\n", abs)
	fmt.Fprintf(os.Stderr, "三条语言实现与夹具在 %s 分支：git checkout %s 再跑。\n",
		previewBranch, previewBranch)
	return false
}

// Run CLI 入口。
func Run(args []string) int {
	mode := ""
	keep := false
	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() (string, bool) {
			if i+1 < len(args) {
				i++
				return args[i], true
			}
			return "", false
		}
		switch {
		case a == "-h" || a == "--help":
			usage()
			return 0
		case a == "--mode":
			v, _ := next()
			mode = v
		case len(a) > 7 && a[:7] == "--mode=":
			mode = a[7:]
		case a == "--keep":
			keep = true
		default:
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		}
	}

	if mode != "" && !containsStr(allModes, mode) {
		fmt.Fprintf(os.Stderr, "✗ --mode 仅支持 %v，得到 %s\n", allModes, mode)
		return 2
	}
	_ = keep

	if !requireFixture() {
		return 1
	}

	// 夹具在（= 在 preview 分支）：真正的双进程比对尚未迁移。
	return runNotMigrated(mode)
}

// runNotMigrated 明确告知哪些部分还没迁。
//
// 不假装跑通：**静默跳过比明确失败更糟**（会让"没测"长得像"测过了"）。
func runNotMigrated(mode string) int {
	fmt.Println("夹具目录在，但双进程比对（HTTP 31 项 / MQ / TCP / PROXY / JOB）尚未迁移。")
	fmt.Println("请用 Python 版：python -m tools.dev.e2e_lang_stub" +
		mapOr(mode, "--mode "+mode))
	fmt.Println()
	fmt.Println("（迁移需把 Go/Rust 构建 + 配置 + 21 个 HTTP 用例 + STOMP/ISO8583 探测搬过来；")
	fmt.Println("  夹具在那边的完整程序已就位，缺的是编排层。）")
	return 1
}

func mapOr(s, alt string) string {
	if s == "" {
		return ""
	}
	return " " + alt
}

func containsStr(list []string, want string) bool {
	for _, s := range list {
		if s == want {
			return true
		}
	}
	return false
}

func usage() {
	fmt.Println("用法: hutil e2e-lang-stub [--mode <模式>] [--keep]")
	fmt.Println()
	fmt.Println("  --mode httpServer|mqServer|tcpServer|proxyServer|jobServer")
	fmt.Println("  --keep    保留 .tmp 产物（排障）")
	fmt.Println()
	fmt.Println("把 lua-fixture 打成交易组 zip，喂给 Go / Rust 两个真进程，")
	fmt.Println("断言同一入参下响应**解码后**一致（HTTP 用 canonical 整平转义/键序）。")
	fmt.Println()
	fmt.Println("需要 impl/testdata/lua-fixture（在 preview/multi-lang 分支）。")
}
