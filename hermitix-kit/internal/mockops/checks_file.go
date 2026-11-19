package mockops

import (
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// checkFILE fileServer:真起 --mode=fileServer,验 HTTP 文件端点。(12 项)
//
// 与其它七项的两点区别(蓝本同款):
//  1. 无脚本引擎(协议层挡板)——没有「热加载已启动」标志,就绪判据是
//     端口监听 + 「组件启动(本模式不使用脚本引擎)」日志;
//  2. fileRoot 指临时目录(start 的 jvmArgs -Dhermitix.fileRoot)——
//     否则会往仓库根 files/ 写,冒烟就带了副作用(零污染原则)。
//
// 断言口径与 mock 仓 FileServerTest 一致(单测 embedded、这里真进程):
// PUT 201 / GET 同内容 / 目录 JSON / 404 / DELETE 204 + 幂等 / 逃逸拒 400 /
// 非 /files/ 前缀 404 / 方法不对 405。
func (x *E2E) checkFILE() {
	tmp, err := os.MkdirTemp("", "hx-mock-e2e-file-")
	if err != nil {
		x.results = append(x.results, result{"FILE 临时目录", false, err.Error()})
		return
	}
	defer os.RemoveAll(tmp)

	r := x.start("fileServer", filePort, "-Dhermitix.fileRoot="+tmp)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(filePort, waitPortDefault) {
		x.results = append(x.results, result{"FILE 端口监听", false, fmt.Sprintf("%d 未监听", filePort)})
		return
	}
	x.results = append(x.results, result{"FILE 端口监听", true, fmt.Sprintf("%d 在听", filePort)})

	if !x.waitLog("fileServer", "组件启动", waitLogDefault) {
		x.results = append(x.results, result{"FILE 模式就绪", false, "未见组件启动日志"})
		return
	}
	x.results = append(x.results, result{"FILE 模式就绪", true, "日志含『组件启动』"})

	// 1) PUT 上传 → 201 + {"path","size"}
	code, body, err := putLocal(filePort, "/files/smoke/a.txt", "hello-file", 8*time.Second)
	if err != nil {
		x.results = append(x.results, result{"FILE 上传", false, err.Error()})
		return
	}
	okPut := code == 201 && strings.Contains(body, "\"path\"") && strings.Contains(body, "\"size\"")
	x.results = append(x.results, result{"FILE 上传(PUT 201+JSON)", okPut,
		fmt.Sprintf("HTTP %d body=%s", code, detail(body, 60))})
	if !okPut {
		return
	}

	// 2) GET 下载 → 同内容(证明 PUT 真的落了盘、路径解析一致)
	got, err := localGet(filePort, "/files/smoke/a.txt", 8*time.Second, nil)
	if err != nil {
		x.results = append(x.results, result{"FILE 下载", false, err.Error()})
		return
	}
	x.results = append(x.results, result{"FILE 下载(GET 同内容)", got == "hello-file",
		"body=" + detail(got, 60)})
	if got != "hello-file" {
		return
	}

	// 3) GET 目录 → JSON 列表含 a.txt
	lst, err := localGet(filePort, "/files/smoke", 8*time.Second, nil)
	if err != nil {
		x.results = append(x.results, result{"FILE 列目录", false, err.Error()})
		return
	}
	x.results = append(x.results, result{"FILE 列目录(JSON entries)", strings.Contains(lst, "a.txt"),
		"body=" + detail(lst, 90)})

	// 4) GET 不存在 → 404
	code404, _, err := getLocalStatus(filePort, "/files/smoke/none.txt")
	x.results = append(x.results, result{"FILE 不存在 404", err == nil && code404 == 404,
		fmt.Sprintf("HTTP %d err=%v", code404, err)})

	// 5) DELETE → 204
	codeDel, _, err := deleteLocal(filePort, "/files/smoke/a.txt", 8*time.Second)
	x.results = append(x.results, result{"FILE 删除(DELETE 204)", err == nil && codeDel == 204,
		fmt.Sprintf("HTTP %d err=%v", codeDel, err)})
	if err != nil || codeDel != 204 {
		return
	}

	// 6) 重复 DELETE → 幂等 204(deleteIfExists 恒 true)
	codeDel2, _, _ := deleteLocal(filePort, "/files/smoke/a.txt", 8*time.Second)
	x.results = append(x.results, result{"FILE 重复删除幂等 204", codeDel2 == 204,
		fmt.Sprintf("HTTP %d", codeDel2)})

	// 7) 删除后 GET → 404
	codeAfter, _, _ := getLocalStatus(filePort, "/files/smoke/a.txt")
	x.results = append(x.results, result{"FILE 删除后 GET 404", codeAfter == 404,
		fmt.Sprintf("HTTP %d", codeAfter)})

	// 8) 路径逃逸:/files/../escape.txt → 400 且不落临时目录外
	codeEsc, _, err := putEscape(filePort, "/files/../escape.txt", "EVIL")
	escaped := false
	if _, statErr := os.Stat(filepath.Join(filepath.Dir(tmp), "escape.txt")); statErr == nil {
		escaped = true
	}
	x.results = append(x.results, result{"FILE 路径逃逸拒(400 且不落根外)",
		err == nil && codeEsc == 400 && !escaped,
		fmt.Sprintf("HTTP %d 落根外=%t", codeEsc, escaped)})

	// 9) 非 /files/ 前缀 → 404
	codeOther, _, _ := getLocalStatus(filePort, "/other")
	x.results = append(x.results, result{"FILE 非 /files/ 前缀 404", codeOther == 404,
		fmt.Sprintf("HTTP %d", codeOther)})

	// 10) 方法不对 → 405
	codePost, _, err := postLocal(filePort, "/files/smoke/b.txt", "x", 8*time.Second)
	x.results = append(x.results, result{"FILE 方法不对 405", err == nil && codePost == 405,
		fmt.Sprintf("HTTP %d err=%v", codePost, err)})
}

// putLocal 本地 PUT(封装状态码 + 响应体)。
func putLocal(port int, path, body string, timeout time.Duration) (int, string, error) {
	req, err := http.NewRequest(http.MethodPut, fmt.Sprintf("http://127.0.0.1:%d%s", port, path), strings.NewReader(body))
	if err != nil {
		return 0, "", err
	}
	return doLocal(req, timeout)
}

// deleteLocal 本地 DELETE。
func deleteLocal(port int, path string, timeout time.Duration) (int, string, error) {
	req, err := http.NewRequest(http.MethodDelete, fmt.Sprintf("http://127.0.0.1:%d%s", port, path), nil)
	if err != nil {
		return 0, "", err
	}
	return doLocal(req, timeout)
}

// postLocal 本地 POST(验 405 用)。
func postLocal(port int, path, body string, timeout time.Duration) (int, string, error) {
	req, err := http.NewRequest(http.MethodPost, fmt.Sprintf("http://127.0.0.1:%d%s", port, path), strings.NewReader(body))
	if err != nil {
		return 0, "", err
	}
	return doLocal(req, timeout)
}

// putEscape 路径逃逸专用:URL 的 Path/RawPath 都设原样——
// Go 的 http.NewRequest 会保留 dot 段,但 url.Parse 对 RawPath 的规范化
// 偶尔会吃掉「..」;显式双写确保线上发出去的请求行就是 /files/../escape.txt
// (等价 curl --path-as-is)。
func putEscape(port int, path, body string) (int, string, error) {
	req, err := http.NewRequest(http.MethodPut, "http://127.0.0.1", strings.NewReader(body))
	if err != nil {
		return 0, "", err
	}
	req.URL.Host = fmt.Sprintf("127.0.0.1:%d", port)
	req.URL.Path = path
	req.URL.RawPath = path
	return doLocal(req, 8*time.Second)
}

// getLocalStatus 只要状态码的 GET(404/405 类断言用)。
func getLocalStatus(port int, path string) (int, string, error) {
	req, err := http.NewRequest(http.MethodGet, fmt.Sprintf("http://127.0.0.1:%d%s", port, path), nil)
	if err != nil {
		return 0, "", err
	}
	return doLocal(req, 8*time.Second)
}

// doLocal 发请求并收完(本机口径:不走代理——netlocal 同理,这里客户端只用于
// 状态码/体断言,超时随调用点)。
func doLocal(req *http.Request, timeout time.Duration) (int, string, error) {
	resp, err := (&http.Client{Timeout: timeout}).Do(req)
	if err != nil {
		return 0, "", err
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(resp.Body)
	if err != nil {
		return 0, "", err
	}
	return resp.StatusCode, string(b), nil
}
