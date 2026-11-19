package e2esmoke

import (
	"fmt"
	"net"
	"strings"
	"time"

	"hermitix/hutil/internal/netlocal"
)

// checkHTTP 起 httpServer，验：端口监听 → 路由就绪 → 命中 200 + 脚本正文 →
// 未命中 404 → /metrics 暴露接口指标 → 日志 [MODE] 列为模式名。
func checkHTTP(results *[]result) {
	r := start("httpServer", httpPort, results)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(httpPort, waitPortDefault) {
		*results = append(*results, result{"HTTP 端口监听", false, fmt.Sprintf("%d 未监听", httpPort)})
		return
	}
	*results = append(*results, result{"HTTP 端口监听", true, fmt.Sprintf("%d 在听", httpPort)})

	// 路由就绪再发请求（热加载首次扫描在另一线程，端口先通、路由后注册）
	if !waitLog("httpServer", "热加载已启动", waitLogDefault) {
		*results = append(*results, result{"HTTP 路由就绪", false, "15s 内未见首次扫描完成"})
		return
	}
	*results = append(*results, result{"HTTP 路由就绪", true, "日志含『热加载已启动』"})

	// 1) 命中样例交易
	resp, err := netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d/api/groupA/ping", httpPort), 5*time.Second)
	if err != nil {
		*results = append(*results, result{"HTTP 命中 200 + 脚本正文", false, err.Error()})
	} else {
		body := readAll(resp)
		ok := resp.StatusCode == 200 && strings.Contains(body, "groupA")
		*results = append(*results, result{"HTTP 命中 200 + 脚本正文", ok, detail(body, 80)})
	}

	// 2) 未命中应 404
	//    **非 HTTP 失败也必须记成一项 FAIL**：Go 侧 err != nil 时若直接 return，
	//    会跳过 defer 里的 stop 之外的所有后续检查（Python 侧栽过：端口被残留进程占着，
	//    404 断言收到 ConnectionRefused，整轮 e2e 无任何输出）。
	resp2, err2 := netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d/api/nope", httpPort), 5*time.Second)
	switch {
	case err2 != nil:
		*results = append(*results, result{"HTTP 未命中 404", false,
			"未拿到 HTTP 响应（连接层失败）: " + err2.Error()})
	default:
		body2 := readAll(resp2)
		ok := resp2.StatusCode == 404
		info := fmt.Sprintf("code=%d", resp2.StatusCode)
		if !ok {
			info = fmt.Sprintf("预期 404 实得 %d body=%s", resp2.StatusCode, detail(body2, 60))
		}
		*results = append(*results, result{"HTTP 未命中 404", ok, info})
	}

	// 3) 监控端点：应暴露刚才那次请求的指标（含接口标签 group/transaction）
	resp3, err3 := netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d/metrics", metricsPort), 5*time.Second)
	if err3 != nil {
		*results = append(*results, result{"监控 /metrics 暴露接口指标", false, err3.Error()})
	} else {
		text := readAll(resp3)
		ok := resp3.StatusCode == 200 &&
			strings.Contains(text, "hermitix_requests_total{") &&
			strings.Contains(text, `group="groupA"`)
		*results = append(*results, result{"监控 /metrics 暴露接口指标", ok, detail(text, 70)})
	}

	// 4) 日志 [MODE] 列应为模式名（真起进程、不经 tools.run、无 HERMITIX_MODE）
	//    注：start() 已设 HERMITIX_MODE，故此条同时验「早期日志也带标识」。
	logText := readLog("httpServer")
	okMode := strings.Contains(logText, "[httpServer]")
	*results = append(*results, result{"日志 [MODE] 列为模式名", okMode,
		fmt.Sprintf("含 [httpServer]=%v", okMode)})
}

// checkMQ 起 mqServer，验 STOMP 1.2 握手 + SEND 带 reply-to → MESSAGE 回发。
func checkMQ(results *[]result) {
	r := start("mqServer", mqPort, results)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(mqPort, waitPortDefault) {
		*results = append(*results, result{"MQ 端口监听", false, fmt.Sprintf("%d 未监听", mqPort)})
		return
	}
	*results = append(*results, result{"MQ 端口监听", true, fmt.Sprintf("%d 在听", mqPort)})

	// 路由就绪再握手（MQ 交易路由如 rpc/accountQuery 注册晚于端口监听）
	if !waitLog("mqServer", "热加载已启动", waitLogDefault) {
		*results = append(*results, result{"MQ 路由就绪", false, "15s 内未见首次扫描完成"})
		return
	}
	*results = append(*results, result{"MQ 路由就绪", true, "日志含『热加载已启动』"})

	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", mqPort), 5*time.Second)
	if err != nil {
		*results = append(*results, result{"MQ STOMP 连接", false, err.Error()})
		return
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))

	// CONNECT 握手。STOMP 帧以 NULL(0x00) 结尾，按 NULL 分帧即可，免手算 content-length。
	if _, err := conn.Write([]byte("CONNECT\naccept-version:1.2\nhost:t\n\n\x00")); err != nil {
		*results = append(*results, result{"MQ STOMP CONNECTED 握手", false, err.Error()})
		return
	}
	data := readUntilNULL(conn)
	okHand := strings.HasPrefix(data, "CONNECTED")
	*results = append(*results, result{"MQ STOMP CONNECTED 握手", okHand, detail(data, 40)})
	if !okHand {
		return
	}

	// 请求-应答：SEND 带 reply-to → 期望 MESSAGE 回发（回显 correlation-id）
	send := "SEND\ndestination:/queue/account.query\nreply-to:/temp-queue/r1\n" +
		"correlation-id:corr-1\n\n{\"acct\":\"622200001\"}\x00"
	if _, err := conn.Write([]byte(send)); err != nil {
		*results = append(*results, result{"MQ SEND reply-to → MESSAGE", false, err.Error()})
		return
	}
	data2 := readUntilNULL(conn)
	okRPC := strings.HasPrefix(data2, "MESSAGE") && strings.Contains(data2, "corr-1")
	*results = append(*results, result{"MQ SEND reply-to → MESSAGE", okRPC, detail(data2, 60)})
}
