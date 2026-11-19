package e2esmoke

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"hermitix/hutil/internal/netlocal"
	"hermitix/hutil/internal/paths"
)

// checkPROXY 代理挡板：本地假上游 + 真起 proxyServer，验证转发与落盘记录。
//
// 这是六项里最重的一项，验的是 0.2.0 的主功能「拦截式转发」：
//   - 转发：请求 → 上游 → 客户端，且记录含上游响应体；
//   - 拦截分流：同一条交易按 header 换下游（回不同体才分得出来）；
//   - 回落：拦截脚本跑了但没指定目标 → 回落静态 upstream（不是不转发）。
func checkPROXY(results *[]result) {
	// 1) 两个假上游（极简 HTTP：按端口回不同体，EOF 即关）
	//    回不同体才能证明「拦截分流」真的换了下游——都回同一份就分不出来了。
	up1, err1 := startFakeUpstream(upstream1, "UPSTREAM_OK")
	up2, err2 := startFakeUpstream(upstream2, "UPSTREAM_B")
	if err1 != nil || err2 != nil {
		*results = append(*results, result{"PROXY 假上游启动", false,
			fmt.Sprintf("err1=%v err2=%v", err1, err2)})
		return
	}
	defer up1.stop()
	defer up2.stop()

	scripts := filepath.Join(paths.ScriptsDir, "proxyServer")

	// 2) 写入指向本地上游的交易组 zip（脚本目录是运行期产物，不入库）
	writeTxZip(scripts, "smoke", "ping", "/api/ping", "",
		"void execute(a, b) {}")

	// 2b) 拦截交易组：按 header 分流到不同下游
	writeTxZip(scripts, "icept", "route", "/api/route", "intercept: intercept",
		"void intercept(request, response) {\n"+
			"    if (request.getHeader('x-target') == 'B') {\n"+
			"        request.setUpstream(com.bb_docs.hermitix.mock.server.engine.proxy."+
			"ProxyGroovyScriptEngine.Upstream.of('127.0.0.1', "+itoa(upstream2)+"))\n"+
			"    }\n"+
			"}\n"+
			"void execute(request, response) { }\n")

	// 清理运行期产物：proxyServer 无自带脚本（git 未跟踪任何文件），整目录删掉即可
	// ——只删子项会留下空的 scripts/proxyServer/.unpacked/。
	defer os.RemoveAll(scripts)

	r := start("proxyServer", proxyPort, results)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(proxyPort, waitPortDefault) {
		*results = append(*results, result{"PROXY 端口监听", false, fmt.Sprintf("%d 未监听", proxyPort)})
		return
	}
	*results = append(*results, result{"PROXY 端口监听", true, fmt.Sprintf("%d 在听", proxyPort)})

	if !waitLog("proxyServer", "热加载已启动", waitLogDefault) {
		*results = append(*results, result{"PROXY 路由就绪", false, "未见首次扫描完成"})
		return
	}
	*results = append(*results, result{"PROXY 路由就绪", true, "日志含『热加载已启动』"})

	// 3) 转发：应拿到上游的体
	resp, err := netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d/api/ping", proxyPort), 8*time.Second)
	if err != nil {
		*results = append(*results, result{"PROXY 转发上游 + 回客户端", false, err.Error()})
		return
	}
	body := readAll(resp)
	okFwd := resp.StatusCode == 200 && body == "UPSTREAM_OK"
	*results = append(*results, result{"PROXY 转发上游 + 回客户端", okFwd,
		fmt.Sprintf("HTTP %d body=%s", resp.StatusCode, detail(body, 60))})
	if !okFwd {
		return
	}

	// 4) 记录文件应生成且含上游响应体（Base64）
	recdir := filepath.Join(scripts, "records", "smoke")
	recfile := waitRecordFile(recdir, 5*time.Second)
	if recfile == "" {
		*results = append(*results, result{"PROXY 记录落盘", false, "未见记录文件: " + recdir})
		return
	}
	want := base64.StdEncoding.EncodeToString([]byte("UPSTREAM_OK"))
	line := lastLine(recfile)
	*results = append(*results, result{"PROXY 记录含上游响应体", strings.Contains(line, want),
		fmt.Sprintf("%s len=%d", filepath.Base(recfile), len(line))})

	// 5) 拦截链路：同一条交易按 header 分流到不同下游
	b1, err := localGet(proxyPort, "/api/route", 8*time.Second, nil)
	if err != nil {
		*results = append(*results, result{"PROXY 拦截分流", false, err.Error()})
		return
	}
	okFallback := b1 == "UPSTREAM_OK"
	*results = append(*results, result{"PROXY 拦截未指定 → 回落静态上游", okFallback,
		"body=" + detail(b1, 60)})

	b2, err := localGet(proxyPort, "/api/route", 8*time.Second,
		map[string]string{"x-target": "B"})
	if err != nil {
		*results = append(*results, result{"PROXY 拦截分流", false, err.Error()})
		return
	}
	okRoute := b2 == "UPSTREAM_B"
	*results = append(*results, result{"PROXY 拦截指定下游 → 分流到 B", okRoute,
		"body=" + detail(b2, 60)})

	// 6) 拦截交易的记录里应含**两个**下游的响应体——证明记录没把分流前后混为一谈。
	recdir2 := filepath.Join(scripts, "records", "icept")
	recfile2 := waitRecordFile(recdir2, 5*time.Second)
	if recfile2 == "" {
		*results = append(*results, result{"PROXY 拦截交易记录落盘", false, "未见记录文件: " + recdir2})
		return
	}
	var bodies []string
	for _, l := range strings.Split(strings.TrimSpace(readFileText(recfile2)), "\n") {
		if l == "" {
			continue
		}
		var m map[string]any
		if err := json.Unmarshal([]byte(l), &m); err == nil {
			if s, ok := m["respBodyB64"].(string); ok {
				bodies = append(bodies, s)
			}
		}
	}
	wantB := base64.StdEncoding.EncodeToString([]byte("UPSTREAM_B"))
	okBoth := contains(bodies, want) && contains(bodies, wantB)
	*results = append(*results, result{"PROXY 拦截记录含两个下游的响应", okBoth,
		fmt.Sprintf("%d 条记录", len(bodies))})
}

// fakeUpstream 一个极简本地 HTTP 服务：任何 GET 都回 tag。
type fakeUpstream struct {
	port   int
	server *http.Server
}

func startFakeUpstream(port int, tag string) (*fakeUpstream, error) {
	ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", port))
	if err != nil {
		return nil, err
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Length", itoa(len(tag)))
		_, _ = w.Write([]byte(tag))
	})
	srv := &http.Server{Handler: mux}
	go func() { _ = srv.Serve(ln) }()
	return &fakeUpstream{port: port, server: srv}, nil
}

func (f *fakeUpstream) stop() {
	if f != nil && f.server != nil {
		_ = f.server.Close()
	}
}
