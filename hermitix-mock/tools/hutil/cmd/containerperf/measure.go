package containerperf

import (
	"archive/zip"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

// zipDir 把目录打成 zip（lang 挡板只认 zip 交易组）。
//
// 与 Python 版 `_lang_scripts` / `go_scripts_dir` 同口径：按 sorted(rglob) 顺序写入，
// 保证两次打包的字节一致（便于复现）。
func zipDir(srcDir, zipPath string) error {
	zf, err := os.Create(zipPath)
	if err != nil {
		return err
	}
	defer zf.Close()
	zw := zip.NewWriter(zf)
	defer zw.Close()

	var files []string
	err = filepath.Walk(srcDir, func(p string, fi os.FileInfo, err error) error {
		if err != nil {
			return err
		}
		if !fi.IsDir() {
			files = append(files, p)
		}
		return nil
	})
	if err != nil {
		return err
	}
	sort.Strings(files) // 稳定顺序（Python 版 sorted(p.rglob) 同口径）

	for _, p := range files {
		rel, err := filepath.Rel(srcDir, p)
		if err != nil {
			continue
		}
		data, err := os.ReadFile(p)
		if err != nil {
			continue
		}
		w, err := zw.Create(filepath.ToSlash(rel))
		if err != nil {
			return err
		}
		if _, err := w.Write(data); err != nil {
			return err
		}
	}
	return nil
}

// goResult loadclient 的 JSON 输出（末行）。
// goResult loadclient 的 JSON 输出（末行）。
//
// ⚠ **延迟字段必须是 float64**：loadclient 的分位是线性插值算出来的，
// p50_us 带小数（实测 533.4）。Python 的 json.loads 两种都吃，
// Go 的 int64 会直接报 unmarshal 错误——实测栽过，故全部用 float64。
type goResult struct {
	N        int     `json:"n"`
	Errors   int     `json:"errors"`
	S2xx     int     `json:"s2xx"`
	S4xx     int     `json:"s4xx"`
	S5xx     int     `json:"s5xx"`
	TPS      float64 `json:"tps"`
	P50us    float64 `json:"p50_us"`
	P90us    float64 `json:"p90_us"`
	P99us    float64 `json:"p99_us"`
	Minus    float64 `json:"min_us"`
	Maxus    float64 `json:"max_us"`
	Avgus    float64 `json:"avg_us"`
	ElapsedS float64 `json:"elapsed_s"`
}

// buildLoadclient 构建 tools/loadclient（纯 Go、零依赖）。
func buildLoadclient(loadclientDir string) (string, error) {
	out := filepath.Join(".tmp", "loadclient.exe")
	if err := os.MkdirAll(".tmp", 0o755); err != nil {
		return "", err
	}
	cmd := execGo("build", "-o", out, ".")
	cmd.Dir = loadclientDir
	cmd.Env = dockerEnv()
	if b, err := cmd.CombinedOutput(); err != nil {
		return "", fmt.Errorf("构建 loadclient 失败:\n%s", tail(string(b), 800))
	}
	return out, nil
}

// roundResult 一轮压测的结果（客户端 + 服务端双口径）。
type roundResult struct {
	tps     float64 // 客户端 TPS
	errors  int     // 客户端传输错误
	p50     int64   // 客户端 p50（微秒）
	srvRate float64 // 服务端口径 TPS
	hasSrv  bool
}

// oneRound 跑一轮压测，同时用**服务端计数器**夹住测量段。
//
// 为什么要夹住：压测**结束后**再采样会恒为 0（那时没有负载了）。
// 客户端数字在压测机崩溃时不可信（传输错误、丢连接），服务端计数器才是裁判。
//
// ## 预热必须**单独跑一遍**（不能并进测量那一次）
//
// `loadclient -w N` 的预热发生在**进程内、测量段之前**，服务端计数器分不清
// 哪些请求属于预热。若把 before 读在「带预热的那次」之前，服务端增量就会
// **包含预热请求** ⇒ 虚高（实测：c=64 时客户端 36k、服务端 38k，差的正是预热）。
//
// 故预热单独跑一次（结果丢弃），before/after 只围住**测量段**。
func oneRound(exe string, concurrency int, seconds, warmup float64) (*roundResult, error) {
	if warmup > 0 {
		if _, err := runLoadclient(exe, activeURL(), concurrency, warmup, warmup); err != nil {
			return nil, err
		}
	}

	before, okBefore := serverTotalRetry(secs(25))
	out, err := runLoadclient(exe, activeURL(), concurrency, seconds, 0)
	after, okAfter := serverTotalRetry(secs(25))
	if err != nil {
		return nil, err
	}

	r := &roundResult{
		tps:    out.TPS,
		errors: out.Errors,
		p50:    int64(out.P50us),
	}
	// **before/after 任一读不到就判服务端口径无效**——不拿 0 当基准算假速率
	// （实测：首档 series 全无值时 before=0 ⇒ srvRate=after/seconds，虚高近一倍）。
	//
	// ⚠ **已知偏差（如实记录，未修）**：分母用**请求的 `seconds`**（客户端的测量段长），
	// 而 wall-clock 窗口（before 读 → after 读）还含着进程启动/退出与**上一轮连接
	// 还在服务的尾巴**。故服务端口径可能**略高于**客户端（实测 c=4：15.9k vs 13.2k，
	// 差 ~20%）。要做严，得把分母换成实测墙钟——但那会让高负载下的读数被
	// docker exec 的阻塞拉长（另一个方向的假象）。当前口径与 Python 版一致。
	if seconds > 0 && okBefore && okAfter {
		r.srvRate = float64(after-before) / seconds
		r.hasSrv = true
	}
	return r, nil
}

// serverTotalRetry 读服务端计数；高压刚过时容器被占满，读一次可能超时，
// 退开一秒再试一次。返回 (值, 是否读到了有效值)。
func serverTotalRetry(timeout time.Duration) (int, bool) {
	n := serverTotal(timeout)
	if n > 0 {
		return n, true
	}
	time.Sleep(secs(1))
	n = serverTotal(timeout)
	return n, n > 0
}

// activeURL 被测 URL（与并发/时长无关，抽出来只为消除重复字面量）。
func activeURL() string {
	return fmt.Sprintf("http://%s:%d%s", host, httpPort, activePath)
}

func runLoadclient(exe, url string, concurrency int, seconds, warmup float64) (*goResult, error) {
	cmd := exec.Command(exe,
		"-url", url,
		"-c", strconv.Itoa(concurrency),
		"-d", strconv.FormatFloat(seconds, 'g', -1, 64),
		"-w", strconv.FormatFloat(warmup, 'g', -1, 64),
	)
	b, err := cmd.Output()
	if err != nil {
		return nil, fmt.Errorf("loadclient 失败: %v\n%s", err, tail(string(b), 800))
	}
	lines := strings.Split(strings.TrimSpace(string(b)), "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		if strings.HasPrefix(strings.TrimSpace(lines[i]), "{") {
			var r goResult
			if err := jsonUnmarshal(lines[i], &r); err != nil {
				return nil, fmt.Errorf("解析 loadclient 输出失败: %v", err)
			}
			return &r, nil
		}
	}
	return nil, fmt.Errorf("loadclient 输出里没有 JSON 行")
}

// bestOf 跑 repeats 次取**最优**（服务端口径优先）。
//
// 为什么必须多轮：本机单次测量的抖动可达 2.2 倍（同参数两次量到 88k 与 40k）。
// 单次数字连"改动有没有收益"都判不了——本人因此错过一次真实结论。
func bestOf(exe string, concurrency int, seconds, warmup float64, repeats int) *roundResult {
	var best *roundResult
	for i := 0; i < max(1, repeats); i++ {
		r, err := oneRound(exe, concurrency, seconds, warmup)
		if err != nil || r == nil {
			continue
		}
		if best == nil {
			best = r
			continue
		}
		// 服务端口径优先，读不到才退回客户端
		if rateOf(r) > rateOf(best) {
			best = r
		}
	}
	return best
}

func rateOf(r *roundResult) float64 {
	if r == nil {
		return 0
	}
	if r.hasSrv {
		return r.srvRate
	}
	return r.tps
}
