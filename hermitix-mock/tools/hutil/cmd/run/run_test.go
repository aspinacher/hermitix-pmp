package run

import (
	"strings"
	"testing"

	"hermitix/hutil/internal/paths"
)

// 模式校验必须挡住一切非六模式输入——不可比的入参会让挡板用错误配置起来
// （那比启动失败更难查：服务在跑，但行为全错）。
func Test模式校验(t *testing.T) {
	for _, bad := range []string{"", "http", "HTTPSERVER", "tcp", "unknown"} {
		if isMode(bad) {
			t.Fatalf("%q 不应被当成合法模式", bad)
		}
	}
	for _, ok := range []string{"httpServer", "tcpServer", "mqServer", "warServer", "jobServer", "proxyServer"} {
		if !isMode(ok) {
			t.Fatalf("%q 应是合法模式", ok)
		}
	}
}

// 缺模式名必须在**起进程之前**返回——否则会起一个立刻崩的 java。
//
// **这里必须逐个断言具体拒绝路径**，不能只查最终退出码：曾经只断言
// `parseArgs([]string{"--log"})` 返回非零，反向注入把「--log 缺值则拒」改成
// 「不拒」后照样绿——因为 mode 为空这条兜底路径也返回 2，把它盖住了。
// 于是「--log 后面漏写路径」这个真实用法错没人管。
func Test参数解析的拒绝路径(t *testing.T) {
	// --log 缺值：**必须**在这一步被拦（而不是被 mode 兜底顺带拦住）
	o, code := parseArgs([]string{"--log"})
	if o != nil {
		t.Fatalf("--log 缺值应拒绝，opts=%+v", o)
	}
	if code != 2 {
		t.Fatalf("--log 缺值应返回 2，实得 %d", code)
	}
	// 同一个形状，但带模式名时也必须拒（mode 兜底救不了它）
	if o, code = parseArgs([]string{"httpServer", "--log"}); o != nil || code != 2 {
		t.Fatalf("httpServer --log（缺值）应拒绝：opts=%+v code=%d", o, code)
	}
	// 未知选项
	if o, code = parseArgs([]string{"httpServer", "--bogus"}); o != nil || code != 2 {
		t.Fatalf("未知选项应拒绝：opts=%+v code=%d", o, code)
	}
	// 合法输入必须放行
	if o, code = parseArgs([]string{"httpServer", "-b", "-l", "x.log"}); code != 0 {
		t.Fatalf("合法参数被拒：code=%d", code)
	} else if !o.background || o.logFile != "x.log" || o.mode != "httpServer" {
		t.Fatalf("解析结果不对：%+v", o)
	}
	// 空参数 = 什么都不给（无模式名可言）
	if o, code = parseArgs(nil); o != nil || code != 2 {
		t.Fatalf("空参数应拒绝：opts=%v code=%d", o, code)
	}
	// **坏模式名要单独钉住**：它和"空参数"走不同的拒绝理由，别让兜底路径盖住
	if o, code = parseArgs([]string{"bogus"}); o != nil || code != 2 {
		t.Fatalf("坏模式名应拒绝：opts=%+v code=%d", o, code)
	}
}

// 不识别的模式名：**当场拒**（照 Python 版 argparse `choices=RUN_MODES`）。
//
// **这条守的是"模式名必须过六模式表"**：`isMode` 若被放松成前缀匹配，
// 「http」这种半截名就会放行、挡板按错误配置起来（服务在跑但行为全错，
// 比启动失败更难查）。
//
// 另外它还守一个**曾经的实现缺陷**：早先 parseArgs 用"是模式才收、否则当额外
// 参数"的宽松写法，`run bogus` 落进「缺少模式名」路径——报错信息指错方向
// （用户明明给了名字），且 Run 里的 `Invalid mode` 成了没人走的死代码。
// 那条缺陷只在**真起二进制**时才看得见，单测这里钉住「bogus 必须在这一层被拒」。
func Test不识别的模式名被挡(t *testing.T) {
	for _, bad := range []string{"bogusMode", "HTTPSERVER", "http", "httpServe", "tcp"} {
		if o, code := parseArgs([]string{bad}); o != nil || code != 2 {
			t.Fatalf("%q 应被当场拒绝：opts=%+v code=%d", bad, o, code)
		}
		if isMode(bad) {
			t.Fatalf("isMode(%q) = true，应拒绝", bad)
		}
	}
	for _, ok := range paths.RUN_MODES {
		if !isMode(ok) {
			t.Fatalf("isMode(%q) = false，六模式之一应放行", ok)
		}
		if o, code := parseArgs([]string{ok}); code != 0 || o == nil || o.mode != ok {
			t.Fatalf("%q 应被收成模式名：opts=%+v code=%d", ok, o, code)
		}
	}
}

// 额外参数原样透传：--port=9100 这类必须一个不改地送到 java。
func Test额外参数透传(t *testing.T) {
	got := javaArgs("tcpServer", []string{"--port=9100", "-Dx=1"})
	want := []string{"-Dhermitix.log.mode=tcpServer", "-jar", "-", "--mode=tcpServer", "--port=9100", "-Dx=1"}
	if len(got) != len(want) {
		t.Fatalf("javaArgs = %v", got)
	}
	for i := range want {
		if want[i] == "-" {
			continue
		}
		if got[i] != want[i] {
			t.Fatalf("第 %d 个参数 = %q, 想 %q", i, got[i], want[i])
		}
	}
}

// 后台日志缺省路径：用户不给 --log 时用 logs/<mode>.log。
//
// **为什么判的是路径形状而不是后缀**：曾经这里只断言 `HasSuffix(p, ".log")`，
// 反向注入把实现改成 `mode + ".log"`（落到仓库根）后测试照样绿——
// 而"日志落到仓库根"恰是「项目根目录不随意新增文件」这条硬规则的直接违反，
// 且会污染 git status。故这里必须断言在 logs/ 下、且不含 `..`。
func Test后台日志缺省路径(t *testing.T) {
	p := defaultLogPath("httpServer")
	if !strings.Contains(p, "logs") {
		t.Fatalf("缺省日志应落 logs/ 下，实际 %q", p)
	}
	if !strings.HasSuffix(p, "httpServer.log") {
		t.Fatalf("缺省日志 = %q，应含模式名", p)
	}
	if strings.Contains(p, "..") {
		t.Fatalf("路径不应含相对上跳: %q", p)
	}
	// 名字分隔符按平台：Windows 是 '\'，别在测试里写死正斜杠
	if strings.Contains(p, "httpServer.log") && strings.Contains(p, "httpServer.log/") {
		t.Fatalf("模式名后多了路径分隔: %q", p)
	}
}
