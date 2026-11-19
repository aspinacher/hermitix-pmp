// testkit 是 Hermitix 测试工具链的公共小工具（纯 Go、零第三方依赖、可离线）。
//
// 为什么单独造它：tools/dev 下的守卫/e2e 工具在 2026-11-09 被实测出**只有两处**
// 跨 >=3 个工具的逐字重复（8 行窗口扫描，17 个工具）：
//
//	setup_utf8_env 样板（check_lang / e2e_lang_stub / tmp_clean）
//	wait_port 轮询  （check_lang / parity_check / restart_check）
//
// 重复度这么低是有原因的：各工具的等待阈值、判败口径是**各自实测标定**过的
// （项目记忆：「等待逻辑别自己发明，照抄 e2e_smoke」）。所以本工具刻意做得极薄——
// 只提供那两件最通用、最无争议的原语，**不合并各调用方的附加语义**
// （例如 e2e_smoke 的 wait_port 还兼探 MQ 端口、给非 HTTP 服务发 HTTP 会被关连接，
// 那类判断留在调用方）。
//
// 用法：
//
//	testkit wait-port -port 19999 -timeout 25     # 端口通不通；通=exit 0，不通=exit 1，参数错=exit 2
//	testkit utf8                                  # 把 stdin 按 UTF-8 严格校验后原样写到 stdout
//
// 输出契约：人类可读信息一律走 stderr；stdout 只放机器要读的内容（utf8 子命令透传原文）。
package main

import (
	"bufio"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"time"
)

// exitNow 统一出口：信息走 stderr，退出码由调用方给定。
func exitNow(code int, format string, args ...interface{}) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(code)
}

func cmdWaitPort(argv []string) {
	fs := flag.NewFlagSet("wait-port", flag.ContinueOnError)
	port := fs.Int("port", 0, "要探测的 TCP 端口（必填）")
	host := fs.String("host", "127.0.0.1", "目标主机")
	timeout := fs.Float64("timeout", 25, "总超时（秒）")
	interval := fs.Float64("interval", 0.25, "轮询间隔（秒）")
	dial := fs.Float64("dial-timeout", 0, "单次连接超时（秒）；0 = 跟随 interval")
	once := fs.Bool("once", false, "只试一次，不轮询（用于脚本里已知服务已起、只想确认）")
	// 不设 port 默认值：默认值会掩盖「调用方忘了传」这类错误。
	if err := fs.Parse(argv); err != nil {
		exitNow(2, "testkit wait-port: 参数错误: %v", err)
	}
	if *port <= 0 || *port > 65535 {
		exitNow(2, "testkit wait-port: -port 必须是 1..65535，当前 = %d", *port)
	}
	if *timeout <= 0 || *interval <= 0 {
		exitNow(2, "testkit wait-port: -timeout 与 -interval 必须 > 0")
	}
	if *dial < 0 {
		exitNow(2, "testkit wait-port: -dial-timeout 不能为负")
	}
	// dial=0 表示跟随 interval；留这一路是为了让调用方不必同时传两个值。
	dialSecs := *dial
	if dialSecs == 0 {
		dialSecs = *interval
	}

	addr := net.JoinHostPort(*host, strconv.Itoa(*port))
	try := func() bool {
		// 单次连接超时**独立于**轮询间隔：原 check_lang 的实现是 dial 0.5s、
		// 轮询 0.25s——两者不同值。合二为一会静默改变行为，故显式分开。
		conn, err := net.DialTimeout("tcp", addr,
			time.Duration(dialSecs*float64(time.Second)))
		if err != nil {
			return false
		}
		_ = conn.Close()
		return true
	}

	if *once {
		if try() {
			fmt.Fprintf(os.Stderr, "testkit wait-port: %s 可连接\n", addr)
			os.Exit(0)
		}
		fmt.Fprintf(os.Stderr, "testkit wait-port: %s 不可连接\n", addr)
		os.Exit(1)
	}

	deadline := time.Now().Add(time.Duration(*timeout * float64(time.Second)))
	for {
		if try() {
			fmt.Fprintf(os.Stderr, "testkit wait-port: %s 可连接\n", addr)
			os.Exit(0)
		}
		if time.Now().After(deadline) {
			fmt.Fprintf(os.Stderr, "testkit wait-port: %ds 内 %s 一直不可连接\n", int(*timeout), addr)
			os.Exit(1)
		}
		time.Sleep(time.Duration(*interval * float64(time.Second)))
	}
}

func cmdUtf8() {
	// 为什么要有这个子命令：Python 侧 setup_utf8_env() 的样板在三个工具里各写一遍，
	// 且 Git Bash 的 GBK 代码页会把非 ASCII 静默毁掉（项目记忆：中文经 shell 会丢全角标点）。
	// 这里提供一道**严格**校验：stdin 不是合法 UTF-8 就 exit 3，让调用方尽早知道。
	// 注意它只做「校验 + 透传」，不修不猜——坏字节必须显式失败，别悄悄替换成 U+FFFD。
	br := bufio.NewReaderSize(os.Stdin, 64*1024)
	w := bufio.NewWriterSize(os.Stdout, 64*1024)
	defer func() { _ = w.Flush() }()

	// 逐 rune 读，遇到非法序列 ReadRune 返回 U+FFFD 且 size==1。
	for {
		r, size, err := br.ReadRune()
		if size == 0 && err != nil {
			// 只在真的 EOF 时收工；其它读错误显式失败，别当成"读完了"。
			if errors.Is(err, io.EOF) {
				break
			}
			exitNow(3, "testkit utf8: 读取 stdin 失败: %v", err)
		}
		if r == 0xFFFD && size == 1 {
			exitNow(3, "testkit utf8: stdin 含非法 UTF-8 序列（拒绝透传，别让坏字节静默替换）")
		}
		if _, werr := w.WriteRune(r); werr != nil {
			exitNow(3, "testkit utf8: 写 stdout 失败: %v", werr)
		}
		if err != nil {
			break
		}
	}
}

func main() {
	if len(os.Args) < 2 {
		fmt.Fprintf(os.Stderr, "用法: testkit <wait-port|utf8> [选项]\n")
		os.Exit(2)
	}
	switch os.Args[1] {
	case "wait-port":
		cmdWaitPort(os.Args[2:])
	case "utf8":
		cmdUtf8()
	default:
		fmt.Fprintf(os.Stderr, "testkit: 未知子命令 %q（可用: wait-port / utf8）\n", os.Args[1])
		os.Exit(2)
	}
}
