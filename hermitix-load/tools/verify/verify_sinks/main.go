// verify_sinks —— 真机验七个 sink 全都真的出东西。
//
// 判据全是**产物**：文件非空、或者对端真的收到字节。
// 本项目栽过三次"代码接上了而数字没动"（docs/17），所以不看返回值、
// 不看"有没有报错"，只看本机这一侧到底留下了什么。
//
// 七个 sink 的行径分两类，验法也不同——这个区别第一版搞错过：
//
//	落盘/终端型   term（stdout） json / html / jsonl（文件）
//	              → 验本地产物存在且非空
//
//	外推型       otlp → collector，prometheus → Pushgateway，
//	            controller → hermitix-load Controller
//	            → 起一个假对端收字节。**prometheus 是 push 不是 pull**：
//	              它没有 /metrics 可抓（PullExporter 才是），
//	              第一次按 pull 去抓，当然抓不到。
//
//	controller 是特例：standalone 下**设计上**就不推（MetricPush 只有
//	agent 子命令注入）。所以验的是"它把不推说清楚了"，不是"它推了"。
//
// 前置：需要 mockserver？不需要——本脚本打的是 :9 必然连不上，
// 要验的恰恰是"所有数字都失败时 sink 还有没有产出"。
//
// 用法：
//
//	go run ./tools/verify/verify_sinks
package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// 被测脚本：打 :9 必然连不上——sink 该出的东西与压测成败无关。
const script = `
name: sink 全量验证
vars:
  base: "http://127.0.0.1:9"
steps:
  - name: 一步
    request: {method: GET, url: "${base}/x"}
`

// 七个 sink 一次配齐，端口各不相同免得互相抢占。
// 用 @OUT@ 占位符而不是 fmt 拼接：场景里引号/反斜杠一堆，
// 一次替换最容易看出错没错。
const scenTmpl = `
name: 七 sink 全上
script: {type: yaml, path: s.yaml}
pool: {users: 2, workers: {compose: 2, send: 2}}
throttle: {mode: closed}
# 用 duration 不用 iterations：controller sink 按**秒**聚合，
# 只在"出现过第二个不同的秒"时才推（见 flushOld）。
# 1 秒内跑完的话一个秒都没跨过，Close 前的 flush 拿不到数据。
run: {mode: duration, durationSec: 4}
sinks:
  - term
  - {type: json, dir: "@OUT@/results"}
  - {type: html, dir: "@OUT@/results"}
  - {type: jsonl, dir: "@OUT@/results"}
  # 三个外推型 sink 的目标都是假对端。
  # 字段统一是 url——见 internal/scenario/scenario.go validateSinks。
  - {type: prometheus, url: "http://127.0.0.1:17711", intervalSec: 1}
  - {type: otlp, url: "http://127.0.0.1:17712", intervalSec: 1}
  - {type: controller, url: "http://127.0.0.1:17713", agentId: "sinkcheck", intervalSec: 1}
`

// 三个假对端的端口与标签（prometheus 是 push，otlp 是 collector，
// controller 在单机下设计上就不推——见 4b 段断言）。
var peers = []struct {
	tag  string
	port string
}{
	{"prometheus", "127.0.0.1:17711"},
	{"otlp", "127.0.0.1:17712"},
	{"controller", "127.0.0.1:17713"},
}

// 各对端收到的字节数（drain goroutine 写，主流程在读之前 sleep 过，够用）。
var got = map[string]int{"prometheus": 0, "otlp": 0, "controller": 0}

func main() {
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	out := filepath.Join(root, "bin", "sinkcheck")

	if _, err := os.Stat(exe); err != nil {
		fail("先跑 tools\\build\\build.cmd")
	}

	scenDir := filepath.Join(out, "scen")
	if err := os.MkdirAll(scenDir, 0o755); err != nil {
		fail("建目录失败: %v", err)
	}
	if err := os.WriteFile(filepath.Join(scenDir, "s.yaml"), []byte(script), 0o644); err != nil {
		fail("写脚本失败: %v", err)
	}
	scenPath := filepath.Join(scenDir, "scen.yaml")
	// Windows 路径里的反斜杠在 YAML 双引号串里是转义字符，换成 /（与 py 版一致）
	scenBody := strings.ReplaceAll(scenTmpl, "@OUT@", filepath.ToSlash(out))
	if err := os.WriteFile(scenPath, []byte(scenBody), 0o644); err != nil {
		fail("写场景失败: %v", err)
	}

	// 起三个假对端。只 accept + recv，不解析协议——
	// 这里验的是"本机这一侧真的发出去了"，不是"协议对不对"
	// （协议另有单测；而失败的主要原因从来是"压根没发"）。
	fmt.Println("=== 1. 起三个假对端（prometheus pushgateway / otlp / controller）===")
	for _, p := range peers {
		go drain(p.tag, p.port)
		fmt.Printf("  监听 %s ← %s\n", p.port, p.tag)
	}

	fmt.Println("=== 2. 跑场景 ===")
	ctx, cancel := context.WithTimeout(context.Background(), 180*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, exe, "run", scenPath)
	cmd.Dir = root
	var stdout, stderr strings.Builder
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil && ctx.Err() == context.DeadlineExceeded {
		fail("场景 180 秒内没跑完")
	}
	log := stdout.String() + stderr.String()
	_ = os.WriteFile(filepath.Join(out, "run.log"), []byte(log), 0o644)

	// 外推型 sink 有 intervalSec + 缓冲区，给它时间把最后几批推完。
	time.Sleep(2 * time.Second)

	fmt.Println("=== 3. 落盘/终端型：本地产物 ===")
	results := filepath.Join(out, "results")
	entries, err := os.ReadDir(results)
	var files []string
	if err == nil {
		for _, e := range entries {
			if !e.IsDir() {
				files = append(files, e.Name())
			}
		}
		sort.Strings(files)
	}
	shown := strings.Join(files, ", ")
	if shown == "" {
		shown = "（空）"
	}
	fmt.Printf("  results/ 下: %s\n", shown)

	find := func(suffix string) string {
		for _, f := range files {
			if strings.HasSuffix(f, suffix) {
				return filepath.Join(results, f)
			}
		}
		return ""
	}

	jf := find(".json")
	if jf == "" {
		fail("json sink 没产文件")
	}
	it := digIter(mustJSON(jf))
	fmt.Printf("  json   : 存在，iterations=%v\n", it)
	if it == 0 {
		fail("json 里没有迭代数——报表口径对不上")
	}

	hf := find(".html")
	if hf == "" {
		fail("html sink 没产文件")
	}
	st, err := os.Stat(hf)
	hsize := int64(0)
	if err == nil {
		hsize = st.Size()
	}
	fmt.Printf("  html   : %d 字节\n", hsize)
	if hsize < 2000 {
		fail("html 太小（%d 字节），不像完整报表", hsize)
	}

	lf := find(".jsonl")
	if lf == "" {
		fail("jsonl sink 没产文件")
	}
	lraw, err := os.ReadFile(lf)
	if err != nil {
		fail("读 jsonl 失败: %v", err)
	}
	var llines []string
	for _, x := range strings.Split(string(lraw), "\n") {
		if strings.TrimSpace(x) != "" {
			llines = append(llines, x)
		}
	}
	fmt.Printf("  jsonl  : %d 行\n", len(llines))
	if len(llines) == 0 {
		fail("jsonl 是空的")
	}
	// 每行都得是合法 JSON，否则下游 jq/compare 读不了
	for i, x := range llines {
		if i >= 3 {
			break
		}
		var v any
		if err := json.Unmarshal([]byte(x), &v); err != nil {
			fail("jsonl 第 %d 行不是合法 JSON: %v", i+1, err)
		}
	}
	fmt.Println("  jsonl  : 前几行均为合法 JSON")

	if !strings.Contains(log, "压测结束") && !strings.Contains(log, "总迭代") {
		fail("term 报表没出现在输出里")
	}
	fmt.Println("  term   : 报表在 stdout")

	fmt.Println("=== 4. 外推型：对端真的收到字节了吗 ===")
	for _, tag := range []string{"prometheus", "otlp"} {
		fmt.Printf("  %-11s 收到 %6d 字节\n", tag, got[tag])
		if got[tag] <= 0 {
			fail("%s sink 一个字节都没推出去", tag)
		}
	}

	// controller：standalone 下设计上不推，验的是"把不推说清楚了"。
	fmt.Println("=== 4b. controller sink：单机下必须说清「无处可推」===")
	if !strings.Contains(log, "无处可推") {
		fail("单机下配了 controller sink 却没警告——" +
			"用户会以为在回传，而 Controller 一直没数据")
	}
	fmt.Println("  ok: 日志明确说了单机无处可推")
	if got["controller"] != 0 {
		// 防御性断言：哪天有人把单机也接上了，这里要改成验"真的推了"，
		// 而不是继续放行一个与文档矛盾的行为。
		fail("单机下 controller 竟推出 %d 字节，与设计不符", got["controller"])
	}
	fmt.Printf("  ok: 确实没有推（%d 字节），与设计一致\n", got["controller"])

	fmt.Println("\n=== 七个 sink 全部有产出 ===")
	fmt.Printf("落盘/终端：term=stdout，json/html/jsonl=文件（iterations=%v）\n", it)
	fmt.Printf("外推：prometheus %d 字节、otlp %d 字节\n", got["prometheus"], got["otlp"])
	fmt.Println("controller：单机下明确警告不推（这是设计，不是缺陷）")
}

// drain 假对端：accept 一次读一笔（不解析协议），30 秒没连接就收摊。
func drain(tag, port string) {
	srv, err := net.Listen("tcp", port)
	if err != nil {
		return // 端口被占就静默放弃，与 py 版一致：后面字节计数自然为 0
	}
	if tl, ok := srv.(*net.TCPListener); ok {
		tl.SetDeadline(time.Now().Add(30 * time.Second))
	}
	for {
		c, err := srv.Accept()
		if err != nil {
			return // 超时/关了 = 收摊
		}
		_ = c.SetReadDeadline(time.Now().Add(3 * time.Second))
		buf := make([]byte, 65536)
		n, _ := c.Read(buf)
		if n > 0 {
			got[tag] += n
		}
		_ = c.Close()
	}
}

// mustJSON 读文件并反序列化；读不了就当场失败（后面没法断言了）。
func mustJSON(path string) any {
	raw, err := os.ReadFile(path)
	if err != nil {
		fail("读 %s 失败: %v", path, err)
	}
	var v any
	if err := json.Unmarshal(raw, &v); err != nil {
		fail("%s 不是合法 JSON: %v", path, err)
	}
	return v
}

// digIter 在任意形状的 JSON 里找 "iterations" 字段的最大值——
// 报表结构会变，但"有迭代数"这个事实不能变。
func digIter(o any) float64 {
	best := 0.0
	switch v := o.(type) {
	case map[string]any:
		for k, x := range v {
			if k == "iterations" {
				if n, ok := x.(float64); ok && n > best {
					best = n
				}
			}
			if n := digIter(x); n > best {
				best = n
			}
		}
	case []any:
		for _, x := range v {
			if n := digIter(x); n > best {
				best = n
			}
		}
	}
	return best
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
