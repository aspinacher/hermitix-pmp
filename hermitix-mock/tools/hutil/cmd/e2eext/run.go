package e2eext

import (
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"time"

	"hermitix/hutil/internal/netlocal"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/ports"
	"hermitix/hutil/internal/proc"
)

// check 一项验收。
type check struct {
	name   string
	ok     bool
	detail string
}

// Run 入口。
func Run(args []string) int {
	// 只建夹具 jar（供其它工具以子进程调用）——与 Python 的 --build-jar-only 对齐。
	for _, a := range args {
		if a == "--build-jar-only" {
			jar, err := buildFixtureJar()
			if err != nil {
				fmt.Fprintln(os.Stderr, "建夹具 jar 失败:", err)
				return 1
			}
			fmt.Println(jar)
			return 0
		}
	}

	if _, ok := mustJar(); !ok {
		return 1
	}

	var results []check

	if err := os.MkdirAll(paths.Join(paths.TmpDir), 0o755); err != nil {
		fmt.Println("建 .tmp 失败:", err)
		return 1
	}
	jar, err := buildFixtureJar()
	if err != nil {
		fmt.Println("建夹具 jar 失败:", err)
		return 1
	}
	fmt.Printf("fat jar: %s\n夹具 jar: %s\n", filepathBase(fatJar()), filepathBase(jar))

	// **端口占用先拦**：占着就退出，否则断言打到旧服务上（假阳性比失败更难查）。
	if holders := ports.Holders(port); len(holders) > 0 {
		results = append(results, check{"端口可绑定", false,
			fmt.Sprintf("%d 已被占用（PID %s）——先清掉再跑，否则断言会打到旧服务上",
				port, joinPids(holders))})
		return report(results)
	}

	cmd, done, logFile := startStub()
	if cmd == nil {
		return 1
	}
	defer stopStub(cmd, logFile, jar)

	if !waitMyPort(done, port, waitPortTimeout) {
		results = append(results, check{"端口监听", false, fmt.Sprintf("%d 未监听", port)})
		return report(results)
	}

	// 等的必须是「装载完成」而不是「配置启用」——后者由 Starter 构造函数打印，
	// 那时扫描还没跑，/__api 当然是空的。（竞态：早前一直等错标志，白丢一分。）
	loaded := waitLog("扩展服务化层已上线", waitLogTimeout) ||
		waitLog("扩展服务已上线", waitLogTimeout)
	results = append(results, check{"扩展装载完成", loaded, ""})
	if !loaded {
		return report(results)
	}

	// 1) /__api 自描述：应含三个 public 方法、不多不少
	st, body := get("/__api")
	methods := parseMethods(body)
	okAPI := st == 200 && sameSet(methods, []string{"ping", "balance", "nowMs"})
	results = append(results, check{"/__api 列出全部 public 方法", okAPI,
		fmt.Sprintf("methods=%v", methods)})

	// 2) 调一个方法、拿正确 JSON
	st, body = post("/mybank.Tools/ping", `{"args":[]}`)
	results = append(results, check{"POST 调 ping",
		st == 200 && jsonResult(body) == "pong", truncate(body, 60)})

	// 3) 带参 + 数值收窄（1520.40 回来应是 1520.4）
	st, body = post("/mybank.Tools/balance", `{"args":["622200001"]}`)
	results = append(results, check{"POST 调 balance",
		st == 200 && jsonNumber(body) == 1520.4, truncate(body, 60)})

	// 4) 用户方法抛业务异常 ⇒ 500 + error.type 带全限定名、不泄露堆栈
	st, body = post("/mybank.Tools/balance", `{"args":[""]}`)
	okErr := st == 500 && contains(body, "IllegalArgumentException") && !contains(body, "at ")
	// **完整 body 落盘**：判据要看到 error.type 全限定名 + 确认无堆栈，
	// 控制台只给截断预览（长 JSON 刷屏，且中文经终端会乱码）。
	_ = os.WriteFile(filepath.Join(paths.TmpDir, "e2e-ext-error.json"), []byte(body), 0o644)
	results = append(results, check{"业务异常 ⇒ 错误结构", okErr,
		truncate(body, 80) + "（完整见 .tmp/e2e-ext-error.json）"})

	// 5) 交易路由不受影响（扩展层不能截走）
	st, _ = get("/api/groupA/ping")
	results = append(results, check{"交易路由仍可达", st == 200, fmt.Sprintf("code=%d", st)})

	// 6) 未知服务 ⇒ 404（不是 500）
	st, body = post("/com.nope.Nothing/x", `{"args":[]}`)
	results = append(results, check{"未知服务 404", st == 404, fmt.Sprintf("code=%d", st)})

	// 7) 替换成坏 jar ⇒ 旧服务继续可用（坏包就地失败，不拖垮已上线的）
	if err := os.WriteFile(jar, []byte("not-a-jar"), 0o644); err != nil {
		results = append(results, check{"坏 jar 后 /__api 仍可用", false, "写坏 jar 失败: " + err.Error()})
		return report(results)
	}
	time.Sleep(hotScanGrace) // 等一个热扫周期
	st, body = get("/__api")
	results = append(results, check{"坏 jar 后 /__api 仍可用",
		st == 200 && contains(body, "ping"), fmt.Sprintf("code=%d", st)})

	return report(results)
}

// startStub 起真挡板（扩展开关经环境变量打开）。
//
// 返回 (cmd, done)：done 在进程退出时被关闭——waitMyPort 靠它判断
// "是我的进程在听，还是残留的旧进程"（见 helpers.processGone）。
func startStub() (*exec.Cmd, <-chan struct{}, *os.File) {
	log, err := os.Create(logPath())
	if err != nil {
		fmt.Println("建日志失败:", err)
		return nil, nil, nil
	}
	cmd := javaProc()
	cmd.Dir = paths.Root // 运行期 CWD 必须是仓库根
	cmd.Stdout = log
	cmd.Stderr = log
	cmd.Env = append(os.Environ(), "HERMITIX_EXT_ENABLED=true")
	if err := cmd.Start(); err != nil {
		_ = log.Close()
		fmt.Println("启动挡板失败:", err)
		return nil, nil, nil
	}

	done := make(chan struct{})
	go func() {
		_, _ = cmd.Process.Wait()
		close(done)
	}()
	return cmd, done, log
}

// stopStub 收尾：**必须把夹具还原成好 jar**（见包注释第 3 条）。
func stopStub(cmd *exec.Cmd, log *os.File, jar string) {
	if cmd != nil {
		_ = proc.Stop(cmd, 10*time.Second, "e2e-ext")
	}
	if log != nil {
		_ = log.Close()
	}
	// 还原：最后一步刚把 jar 写成了 not-a-jar。不还原会留个坏包在磁盘上，
	// 下一轮/别的脚本全打到坏包上——症状与代码缺陷一模一样，极难分辨。
	if _, err := buildFixtureJar(); err != nil {
		fmt.Fprintln(os.Stderr, "[warn] 还原夹具 jar 失败（请手动重建，否则下一轮会打到坏包上）:", err)
	}
}

func report(results []check) int {
	fmt.Println()
	ok := 0
	for _, c := range results {
		mark := "✗"
		if c.ok {
			mark = "✓"
		}
		line := fmt.Sprintf("  %s %s", mark, c.name)
		if c.detail != "" {
			line += "  [" + c.detail + "]"
		}
		fmt.Println(line)
		if c.ok {
			ok++
		}
	}
	fmt.Printf("\n汇总: %d/%d 通过\n", ok, len(results))
	if ok == len(results) {
		return 0
	}
	return 1
}

// ---- HTTP helpers ----

func get(p string) (int, string) { return do(http.MethodGet, p, "", nil) }

func post(p, body string) (int, string) {
	return do(http.MethodPost, p, body, map[string]string{"Content-Type": "application/json"})
}

func do(method, p, body string, headers map[string]string) (int, string) {
	var rdr io.Reader
	if body != "" {
		rdr = stringsReader(body)
	}
	req, err := http.NewRequest(method, fmt.Sprintf("http://127.0.0.1:%d%s", port, p), rdr)
	if err != nil {
		return 0, err.Error()
	}
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := netlocal.Do(req, 5*time.Second)
	if err != nil {
		// 只有**传输层**失败才到这里（拒连/重置/超时）。
		// 4xx/5xx 不算 error——Go 的 http.Client 正常返回、err == nil（2026-11-11 实测确认），
		// 这与 Python 的 urllib 不同（那边 4xx/5xx 抛 HTTPError，得单独 catch 才读到 body）。
		// 本工具恰要读 4xx/5xx 的 error.type，故 Go 侧反而少一层 catch。
		return 0, err.Error()
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, string(b)
}
