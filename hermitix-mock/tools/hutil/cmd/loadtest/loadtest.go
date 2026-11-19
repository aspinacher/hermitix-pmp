// Package loadtest 挡板负载测试（自建、无公网依赖）：对**真实进程**压
// HTTP / TCP / MQ 三个协议，报 TPS 与延迟分位。
//
// 从 `tools/dev/load_test.py` 迁来。
//
// ## 为什么需要它
//
// `e2e_smoke` 只验装配链（各协议打一发）；本工具提供**按量压测**入口——
// 量化「高 TPS 优化」的收益，并据实调 workerThreads / scriptThreads。
//
// ## 口径与局限（诚实说明）
//
//	· 默认客户端 **受 GIL**（Go 侧实现是 goroutine，无 GIL——见下）。
//	  报的是「客户端给定并发下服务端的表现」，用于**相对比较**与找拐平点。
//	· `--client go` 用 `tools/loadclient`（纯 Go、零依赖）：goroutine + 连接复用，
//	  能把挡板压到饱和、暴露**服务端上限**。
//	· 同时读**服务端 `/metrics` 计数增量**交叉核对：比客户端计数更可信。
//
// ## 与原 Python 版的一处**有意分歧**
//
// `--target lang-go` / `lang-rust` 在 main 上必然失败（那两份实现在
// `preview/multi-lang` 分支）。Python 版对此**抛一个 NotADirectoryError 堆栈**
// （`cwd=impl/go` 不存在），用户看到的是 traceback、没有任何指引。
//
// 本实现改为**明确指路 + exit 3**（与 `check_lang` 的既有约定一致）：
// 那两条 target 在 main 上不可用是**结构性事实**，不是运行期意外。
// 堆栈转储不会让任何人成功，指路才会。
package loadtest

import (
	"fmt"
	"os"
	"path/filepath"
)

// HOST 压测目标主机。
const HOST = "127.0.0.1"

// 默认端口（按 target）。
var defaultPort = map[string]int{
	"http":      11000,
	"tcp":       10002,
	"mq":        16161,
	"lang-go":   11200,
	"lang-rust": 11201,
}

// modeOfTarget Java 挡板的 --mode。
var modeOfTarget = map[string]string{
	"http": "httpServer",
	"tcp":  "tcpServer",
	"mq":   "mqServer",
}

// lang 挡板（预览分支才有）：监控端口各用各的，以免互踩。
var langMetrics = map[string]int{
	"lang-go":   19998,
	"lang-rust": 19997,
}

const (
	langHTTPPath    = "/api/ping"        // lang 挡板的 Lua 夹具路由
	defaultHTTPPath = "/api/groupA/ping" // Java 样例路由
	mqDestination   = "/queue/account.query"
	metricsPort     = 19999
)

// cargoPath ~/.cargo/bin/cargo（本机 cargo 不在 PATH）。
func cargoPath() string {
	home := os.Getenv("USERPROFILE")
	if home == "" {
		home = os.Getenv("HOME")
	}
	return filepath.Join(home, ".cargo", "bin", "cargo.exe")
}

// exitNotApplicable = 3：与 check_lang 同一约定（本分支不适用）。
const exitNotApplicable = 3

// langImplMissing 在 main 上跑 lang-* target 时的指路提示。
//
// 返回 false 表示"应中止"（调用方 exit 3）。
func langImplMissing(target string) bool {
	lang := target[len("lang-"):]
	if _, err := os.Stat(filepath.Join("impl", lang)); err == nil {
		return true // 目录在 ⇒ 不是"缺失"，继续跑
	}
	fmt.Fprintf(os.Stderr,
		"%s 目标需要 impl/%s，但 main 上只保留仓库根 Maven 工程（三条语言实现在 preview/multi-lang 分支）。\n",
		target, lang)
	fmt.Fprintf(os.Stderr, "请切到该分支再跑：git checkout preview/multi-lang && "+
		"python -m tools.dev.load_test --target %s\n", target)
	fmt.Fprintln(os.Stderr, "（main 上可用 target：http / tcp / mq）")
	return false
}
