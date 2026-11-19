package tasks

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net"
	inethttp "net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"hermitix-orbit/tool/pkg/report"
)

// 第六批业务断言：看板实时协作（SSE）+ 项目级导入导出、通知渠道真实投递。
// 对齐 tools/scripts/tools/smoke_board.py / smoke_notify.py。
//
// 两处都要**起本地监听**：
//   - SSE：客户端流式读服务端推送（EventSource 不能带请求头，故用 fetch 流式）
//   - 通知：起本地 HTTP 监听当 webhook 目标 + 假 SMTP 服务器收真实邮件

// runRealtimeChecks 跑第六批。
func runRealtimeChecks(c *Checks) {
	runBoardChecks(c)
	runNotifyChecks(c)
}

// ---------- 看板 SSE + 项目级导入导出 ----------

func runBoardChecks(c *Checks) {
	report.Header("看板实时协作")
	f := c.workspaceF()
	p := c.workspaceP()

	board := c.getExpect("GET "+f+"/board", f+"/board", 0)
	lane := firstLane(board)
	if lane == nil {
		c.postExpect("POST "+f+"/lanes", f+"/lanes", map[string]any{"name": "待办"}, 0)
		board = c.getExpect("GET "+f+"/board（补阶段）", f+"/board", 0)
		lane = firstLane(board)
	}
	if lane == nil {
		c.fail("看板 SSE 实时流：无法准备阶段（lanes 为空）", "")
		return
	}

	// 建流连接（Bearer + Accept: text/event-stream），先等 ready 回执
	events := &sseRecorder{ready: make(chan struct{}), changed: make(chan struct{})}
	done := events.start(c.base+f+"/board/stream", c.token)
	select {
	case <-events.ready:
	case <-time.After(8 * time.Second):
	}
	_ = done

	// 触发一次变更：新建卡片 → 宿主把 board.todo.changed 转发给这条连接
	c.postExpect("POST "+f+"/todos", f+"/todos", map[string]any{
		"laneId": lane["id"], "title": "SSE-联动卡片",
	}, 0)
	select {
	case <-events.changed:
	case <-time.After(8 * time.Second):
	}

	change := events.firstPayload("board.todo.changed")
	c.truthy("看板 SSE 实时流：连上后收到他人卡片变更事件",
		change != nil && stringValue(change["event"]) == "todo.created",
		fmt.Sprintf("%v", change))

	// 项目级导出：整个项目所有工作类型的看板进一个 JSON
	exported := c.getExpect("GET "+f+"/project-board/export", f+"/project-board/export", 0)
	boards := listOf(exported["boards"])
	hasFunctional := false
	for _, b := range boards {
		if b["workType"] == c.entity("workspace.aliasF") {
			hasFunctional = true
		}
	}
	c.truthy("项目级看板导出：含各工作类型的 boards[]（format=hermitix-orbit.project-board）",
		exported["format"] == "hermitix-orbit.project-board" && hasFunctional,
		fmt.Sprintf("format=%v boards=%d", exported["format"], len(boards)))

	// 项目级导入：落到 body 里**指定**的工作类型（与路由里的 workType 无关）
	result := c.postExpect("POST "+f+"/project-board/import", f+"/project-board/import", map[string]any{
		"mode": "MERGE",
		"boards": []any{map[string]any{
			"workType": c.entity("workspace.aliasP"),
			"lanes": []any{map[string]any{
				"name": "项目导入阶段",
				"todos": []any{map[string]any{
					"title": "项目导入卡片", "priority": c.entity("defect.priority"),
				}},
			}},
		}},
	}, 0)

	perfBoard := c.getExpect("GET "+p+"/board", p+"/board", 0)
	perfTitles := todoTitles(perfBoard)
	c.truthy("项目级看板导入：落到 body 指定的工作类型工作空间",
		numberValue(result["boards"]) == 1 && numberValue(result["todos"]) == 1 &&
			containsString(perfTitles, "项目导入卡片"),
		fmt.Sprintf("result=%v perfTitles=%v", result, perfTitles))
}

// firstLane 取看板第一个阶段。
func firstLane(board map[string]any) map[string]any {
	lanes := listOf(board["lanes"])
	if len(lanes) == 0 {
		return nil
	}
	return lanes[0]
}

// todoTitles 收集看板上全部卡片标题。
func todoTitles(board map[string]any) []string {
	var titles []string
	for _, lane := range listOf(board["lanes"]) {
		for _, todo := range listOf(lane["todos"]) {
			if title := stringValue(todo["title"]); title != "" {
				titles = append(titles, title)
			}
		}
	}
	return titles
}

func containsString(list []string, want string) bool {
	for _, s := range list {
		if s == want {
			return true
		}
	}
	return false
}

// sseRecorder 流式读 SSE，记录事件名与载荷。
type sseRecorder struct {
	ready   chan struct{}
	changed chan struct{}

	mu         sync.Mutex
	events     []sseEvent
	readyOnce  sync.Once
	changeOnce sync.Once
}

type sseEvent struct {
	name    string
	payload map[string]any
}

// start 起后台协程读 SSE 流。
func (r *sseRecorder) start(url, token string) *sseRecorder {
	go r.read(url, token)
	return r
}

func (r *sseRecorder) read(url, token string) {
	req, err := inethttp.NewRequest("GET", url, nil)
	if err != nil {
		r.signalReady()
		return
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "text/event-stream")

	client := &inethttp.Client{Timeout: 30 * time.Second, Transport: &inethttp.Transport{Proxy: nil}}
	resp, err := client.Do(req)
	if err != nil {
		r.signalReady()
		return
	}
	defer func() { _ = resp.Body.Close() }()

	name := ""
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for scanner.Scan() {
		line := strings.TrimRight(scanner.Text(), "\r\n")
		switch {
		case strings.HasPrefix(line, "event:"):
			name = strings.TrimSpace(strings.TrimPrefix(line, "event:"))
		case strings.HasPrefix(line, "data:"):
			payload := map[string]any{}
			_ = json.Unmarshal([]byte(strings.TrimSpace(strings.TrimPrefix(line, "data:"))), &payload)
			r.append(sseEvent{name: name, payload: payload})
			switch name {
			case "ready":
				r.signalReady()
			case "board.todo.changed":
				r.signalChanged()
				return
			}
		}
	}
	// 流断了也当「已连过」，让调用方继续走后面的断言
	r.signalReady()
}

func (r *sseRecorder) append(e sseEvent) {
	r.mu.Lock()
	r.events = append(r.events, e)
	r.mu.Unlock()
}

func (r *sseRecorder) signalReady() {
	if r.ready != nil {
		r.readyOnce.Do(func() { close(r.ready) })
	}
}

func (r *sseRecorder) signalChanged() {
	if r.changed != nil {
		r.changeOnce.Do(func() { close(r.changed) })
	}
}

// firstPayload 取某类事件的第一个载荷。
func (r *sseRecorder) firstPayload(name string) map[string]any {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, e := range r.events {
		if e.name == name {
			return e.payload
		}
	}
	return nil
}

// ---------- 通知真实投递 ----------

// notifyCapture 记录 webhook 监听收到的请求。
type notifyCapture struct {
	mu       sync.Mutex
	requests []notifyRequest
}

type notifyRequest struct {
	method  string
	path    string
	headers map[string]string
	body    string
}

func (n *notifyCapture) add(req notifyRequest) {
	n.mu.Lock()
	n.requests = append(n.requests, req)
	n.mu.Unlock()
}

func (n *notifyCapture) count() int {
	n.mu.Lock()
	defer n.mu.Unlock()
	return len(n.requests)
}

// last 取最后一次（count 之前的）请求；from 是起始下标。
func (n *notifyCapture) since(from int) []notifyRequest {
	n.mu.Lock()
	defer n.mu.Unlock()
	if from > len(n.requests) {
		return nil
	}
	return append([]notifyRequest(nil), n.requests[from:]...)
}

func (n *notifyCapture) latest() notifyRequest {
	n.mu.Lock()
	defer n.mu.Unlock()
	if len(n.requests) == 0 {
		return notifyRequest{}
	}
	return n.requests[len(n.requests)-1]
}

// startWebhookListener 起本地 HTTP 监听当 webhook 目标。
func startWebhookListener(c *Checks, capture *notifyCapture) (*inethttp.Server, string) {
	listener, err := net.Listen("tcp", mockBindAddr)
	if err != nil {
		return nil, ""
	}
	mux := inethttp.NewServeMux()
	mux.HandleFunc("/", func(w inethttp.ResponseWriter, r *inethttp.Request) {
		length, _ := strconv.Atoi(r.Header.Get("Content-Length"))
		buf := make([]byte, length)
		if length > 0 {
			_, _ = r.Body.Read(buf)
		}
		headers := map[string]string{}
		for k, v := range r.Header {
			if len(v) > 0 {
				headers[strings.ToLower(k)] = v[0]
			}
		}
		capture.add(notifyRequest{
			method: r.Method, path: r.URL.String(), headers: headers, body: string(buf),
		})
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"ok":true}`))
	})
	server := &inethttp.Server{Handler: mux}
	go func() { _ = server.Serve(listener) }()
	return server, mockURLOf(c, listener, "http")
}

func runNotifyChecks(c *Checks) {
	report.Header("通知渠道真实投递")
	F := c.workspaceF()

	capture := &notifyCapture{}
	server, baseURL := startWebhookListener(c, capture)
	if baseURL == "" {
		c.fail("通知真实投递：无法起本地监听", "")
		return
	}
	defer func() { _ = server.Close() }()

	var created []int64
	defer func() {
		for _, id := range created {
			if id > 0 {
				_ = c.delExpect("DELETE /api/v1/notification-channels/{id}", fmt.Sprintf("/api/v1/notification-channels/%d", id), 0)
			}
		}
	}()

	// ① 正常 webhook + 通用 HMAC 签名
	channel := c.postExpect("POST /api/v1/notification-channels（webhook）", "/api/v1/notification-channels",
		map[string]any{
			"name": c.entity("notification.webhookName"), "type": "WEBHOOK", "enabled": true,
			"config": map[string]any{"url": baseURL + "/hook",
				"secret": c.entity("notification.webhookSecret")},
		}, 0)
	cid := numberValue(channel["id"])
	if cid <= 0 {
		return
	}
	created = append(created, cid)

	result := c.postExpect("POST /channels/{id}/test", fmt.Sprintf("/api/v1/notification-channels/%d/test", cid),
		map[string]any{}, 0)
	c.truthy("Webhook 测试消息真实投递成功（SUCCESS）", result["status"] == "SUCCESS", fmt.Sprintf("%v", result))

	hit := capture.latest()
	c.truthy("Webhook 收到 POST 且带 HMAC 签名头",
		hit.method == "POST" && strings.Contains(hit.path, "/hook") &&
			strings.HasPrefix(hit.headers["x-hermitix-orbit-signature"],
				c.entity("notification.webhookSignaturePrefix")),
		fmt.Sprintf("%s %s sig=%s", hit.method, hit.path, hit.headers["x-hermitix-orbit-signature"]))
	c.truthy("Webhook 正文含消息文本", strings.Contains(hit.body, c.entity("notification.testMessageText")), truncate(hit.body, 120))

	recsPath := fmt.Sprintf("/api/v1/notification-channels/records?channelId=%d", cid)
	recs := c.expectList("GET /channels/{id}/records", c.get(recsPath), 0)
	c.truthy("投递结局落记录（channel 下 SUCCESS）",
		len(recs) > 0 && recs[0]["status"] == "SUCCESS", fmt.Sprintf("共 %d 条", len(recs)))

	// ② 缺陷事件 → 该 webhook 真的收到（H-6 × H-9 打通）
	before := capture.count()
	c.postExpect("POST "+F+"/defects（H9）", F+"/defects", map[string]any{
		"title":    c.entity("notification.defectEventTitle"),
		"severity": c.entity("notification.defectEventSeverity"),
		"priority": c.entity("notification.defectEventPriority"),
	}, 0)
	delivered := capture.since(before)
	gotDefect := false
	for _, req := range delivered {
		if strings.Contains(req.body, c.entity("notification.defectEventTitle")) {
			gotDefect = true
		}
	}
	c.truthy("缺陷事件经 webhook 真实投递（监听收到）", gotDefect, fmt.Sprintf("新增 %d 次请求", len(delivered)))

	// ② 钉钉加签：URL 带 timestamp/sign，正文 msgtype:text
	ding := c.postExpect("POST /api/v1/notification-channels（钉钉）", "/api/v1/notification-channels",
		map[string]any{
			"name": c.entity("notification.dingtalkName"), "type": "WEBHOOK", "enabled": true,
			"config": map[string]any{"url": baseURL + "/dingtalk",
				"secret": c.entity("notification.dingtalkSecret"),
				"sign":   c.entity("notification.dingtalkSign")},
		}, 0)
	did := numberValue(ding["id"])
	if did > 0 {
		created = append(created, did)
		dresult := c.postExpect("POST /channels/{id}/test（钉钉）", fmt.Sprintf("/api/v1/notification-channels/%d/test", did),
			map[string]any{}, 0)
		c.truthy("钉钉渠道测试消息投递成功", dresult["status"] == "SUCCESS", fmt.Sprintf("%v", dresult))
		dhit := capture.latest()
		c.truthy("钉钉加签：URL 上带 timestamp 与 sign",
			strings.Contains(dhit.path, "timestamp=") && strings.Contains(dhit.path, "sign="),
			dhit.path)
		c.truthy("钉钉正文为 msgtype:text",
			strings.Contains(dhit.body, `"msgtype"`) && strings.Contains(dhit.body, `"text"`),
			truncate(dhit.body, 120))
	}

	// ③ 打不通的地址 → FAILED（非假成功）
	dead := c.postExpect("POST /api/v1/notification-channels（打不通）", "/api/v1/notification-channels",
		map[string]any{
			"name": c.entity("notification.deadName"), "type": "WEBHOOK", "enabled": true,
			"config": map[string]any{"url": c.entity("notification.deadUrl")},
		}, 0)
	if deadID := numberValue(dead["id"]); deadID > 0 {
		created = append(created, deadID)
		failed := c.postExpect("POST /channels/{id}/test（打不通）", fmt.Sprintf("/api/v1/notification-channels/%d/test", deadID),
			map[string]any{}, 0)
		c.truthy("打不通的 webhook 落 FAILED（非假成功）", failed["status"] == "FAILED", fmt.Sprintf("%v", failed))
	}

	// ④ EMAIL 未配 SMTP → PENDING（诚实标注，不假装成功）
	mail := c.postExpect("POST /api/v1/notification-channels（邮件）", "/api/v1/notification-channels",
		map[string]any{
			"name": c.entity("notification.mailName"), "type": "EMAIL", "enabled": true,
			"config": map[string]any{"to": []any{c.entity("notification.mailTo")}},
		}, 0)
	mid := numberValue(mail["id"])
	if mid <= 0 {
		return
	}
	created = append(created, mid)

	mailResult := c.postExpect("POST /channels/{id}/test（未配 SMTP）", fmt.Sprintf("/api/v1/notification-channels/%d/test", mid),
		map[string]any{}, 0)
	c.truthy("EMAIL 未配 SMTP → PENDING（不算失败）", mailResult["status"] == "PENDING", fmt.Sprintf("%v", mailResult))

	// ⑤ 配了 SMTP 就真发：起假 SMTP，把 notify.smtp.* 指向它
	smtp := startFakeSmtp()
	if smtp == nil {
		return
	}
	defer smtp.close()
	c.putExpect("PUT notify.smtp.*", "/api/v1/system/config", map[string]any{
		"notify.smtp.host": mockHost(c), "notify.smtp.port": strconv.Itoa(smtp.port()),
	}, 0)

	mailed := c.postExpect("POST /channels/{id}/test（配了 SMTP）", fmt.Sprintf("/api/v1/notification-channels/%d/test", mid),
		map[string]any{}, 0)
	c.truthy("EMAIL 配了 SMTP 真发（SUCCESS）", mailed["status"] == "SUCCESS", fmt.Sprintf("%v", mailed))

	message := smtp.waitMessage(3 * time.Second)
	c.truthy("邮件经 SMTP 真实投递（服务端收到报文）", strings.Contains(message, c.entity("notification.testMessageText")),
		truncate(message, 120))

	c.putExpect("PUT notify.smtp.* 复位", "/api/v1/system/config", map[string]any{
		"notify.smtp.host": "", "notify.smtp.port": "",
	}, 0)
}

// ---------- 假 SMTP ----------

// fakeSmtp 吃下一段标准 SMTP 对话，把 DATA 段记下来。
type fakeSmtp struct {
	listener net.Listener
	mu       sync.Mutex
	message  string
	done     chan struct{}
	once     sync.Once
}

func startFakeSmtp() *fakeSmtp {
	listener, err := net.Listen("tcp", mockBindAddr)
	if err != nil {
		return nil
	}
	s := &fakeSmtp{listener: listener, done: make(chan struct{})}
	go s.serve()
	return s
}

func (s *fakeSmtp) port() int {
	if s.listener == nil {
		return 0
	}
	return s.listener.Addr().(*net.TCPAddr).Port
}

func (s *fakeSmtp) serve() {
	conn, err := s.listener.Accept()
	if err != nil {
		return
	}
	defer func() { _ = conn.Close() }()

	reader := bufio.NewReader(conn)
	write := func(line string) {
		_, _ = conn.Write([]byte(line + "\r\n"))
	}
	write("220 fake ESMTP")

	authStep := 0
	var dataLines []string
	inData := false
	for {
		raw, err := reader.ReadString('\n')
		if err != nil {
			return
		}
		line := strings.TrimRight(raw, "\r\n")
		if inData {
			if line == "." {
				inData = false
				s.mu.Lock()
				s.message = strings.Join(dataLines, "\n")
				s.mu.Unlock()
				s.once.Do(func() { close(s.done) })
				write("250 Queued")
			} else {
				dataLines = append(dataLines, line)
			}
			continue
		}
		switch {
		case strings.HasPrefix(line, "EHLO"):
			write("250-fake")
			write("250 AUTH LOGIN")
		case strings.HasPrefix(line, "AUTH LOGIN"):
			authStep = 1
			write("334 VXNlcm5hbWU6")
		case strings.HasPrefix(line, "MAIL FROM"), strings.HasPrefix(line, "RCPT TO"):
			write("250 OK")
		case line == "DATA":
			inData = true
			write("354 End data")
		case line == "QUIT":
			write("221 Bye")
			return
		default:
			// AUTH 的用户名 / 口令（base64）
			authStep++
			if authStep >= 2 {
				write("235 Auth successful")
			} else {
				write("334 UGFzc3dvcmQ6")
			}
		}
	}
}

// waitMessage 等 DATA 段到达（最多等 timeout）。
func (s *fakeSmtp) waitMessage(timeout time.Duration) string {
	select {
	case <-s.done:
	case <-time.After(timeout):
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.message
}

func (s *fakeSmtp) close() {
	if s.listener != nil {
		_ = s.listener.Close()
	}
}
