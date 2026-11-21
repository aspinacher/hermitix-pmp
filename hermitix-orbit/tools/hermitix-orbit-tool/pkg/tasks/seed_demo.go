package tasks

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"

	"hermitix-orbit/tool/pkg/config"
	"os"
	"strconv"
	"time"

)

// seed_demo：往**运行中的平台**灌一批演示数据并逐项核对（T-20 切片 4 由 Python 版等价迁移）。
//
// 与 api_smoke 不同：那个「起自己的服务、走自己的接口」；这个是**往你指定的服务**
// （默认本地容器）灌一份跨模块演示数据，再按功能点逐项回读核对，打印「功能点 → 结果」表。
// 适用：清库重建后快速造一套看得见、点得动的数据。项目已存在则整体跳过（可重复跑）。
type seedDemoTask struct{}

func (seedDemoTask) Run(opts []config.Option) error { return runSeedDemo(nil) }
func (seedDemoTask) RunWith(opts []config.Option, args []string) error { return runSeedDemo(args) }
func (seedDemoTask) Desc() string { return "往运行中的平台灌演示数据并逐项核对" }

func init() { Register("seed_demo", seedDemoTask{}) }

// seedCount 「测试数据要足够多」：核心列表每类默认造这么多条（HERMITIX_SEED_COUNT 可调）。
func seedCount() int {
	n, _ := strconv.Atoi(os.Getenv("HERMITIX_SEED_COUNT"))
	if n < 1 {
		n = 50
	}
	return n
}

// seedClient 极简 HTTP 客户端（带令牌、解信封、可记警告）。直连（绕过系统代理）——
// 打的是本机服务，系统代理会拦导致假失败。
type seedClient struct {
	base     string
	token    string
	warnings []string
}

var seedHTTP = &http.Client{Timeout: 60 * time.Second, Transport: &http.Transport{Proxy: nil}}

func (c *seedClient) call(method, path string, body any, raw []byte, contentType string) map[string]any {
	var rdr io.Reader
	if raw != nil {
		rdr = bytes.NewReader(raw)
	} else if body != nil {
		b, _ := json.Marshal(body)
		rdr = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, c.base+path, rdr)
	if err != nil {
		return map[string]any{"code": -1, "message": err.Error(), "data": nil}
	}
	if rdr != nil {
		if contentType != "" {
			req.Header.Set("Content-Type", contentType)
		} else {
			req.Header.Set("Content-Type", "application/json")
		}
	}
	req.Header.Set("Authorization", "Bearer "+c.token)
	resp, err := seedHTTP.Do(req)
	if err != nil {
		return map[string]any{"code": -1, "message": err.Error(), "data": nil}
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	var payload map[string]any
	if json.Unmarshal(b, &payload) != nil {
		return map[string]any{"code": resp.StatusCode, "message": "HTTP " + strconv.Itoa(resp.StatusCode), "data": nil}
	}
	return payload
}

func (c *seedClient) get(path string) map[string]any { return c.call("GET", path, nil, nil, "") }
func (c *seedClient) post(path string, body any) map[string]any { return c.call("POST", path, body, nil, "") }
func (c *seedClient) put(path string, body any) map[string]any { return c.call("PUT", path, body, nil, "") }
func (c *seedClient) del(path string) map[string]any { return c.call("DELETE", path, nil, nil, "") }

// upload multipart 文件上传（fields 为表单字段；文件字段名固定 file）。
func (c *seedClient) upload(path, filename string, content []byte, fields map[string]string) map[string]any {
	body := &bytes.Buffer{}
	boundary := "----seed" + fmt.Sprintf("%d", time.Now().UnixNano())
	for k, v := range fields {
		fmt.Fprintf(body, "--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n", boundary, k, v)
	}
	fmt.Fprintf(body, "--%s\r\nContent-Disposition: form-data; name=\"file\"; filename=\"%s\"\r\nContent-Type: application/octet-stream\r\n\r\n", boundary, filename)
	body.Write(content)
	fmt.Fprintf(body, "\r\n--%s--\r\n", boundary)
	return c.call("POST", path, nil, body.Bytes(), "multipart/form-data; boundary="+boundary)
}

// ok 成功返回 data，失败记一条警告并返回 nil。
func (c *seedClient) ok(payload map[string]any, label string) map[string]any {
	if code, _ := payload["code"].(float64); code == 0 {
		if data, ok := payload["data"].(map[string]any); ok {
			return data
		}
		return map[string]any{}
	}
	msg, _ := payload["message"].(string)
	c.warnings = append(c.warnings, fmt.Sprintf("%s：%s", label, msg))
	return nil
}

// seedLogin 用指定账号换令牌（不带令牌的裸登录）。
func seedLogin(base, username, password string) string {
	c := &seedClient{base: base}
	payload := c.call("POST", "/api/v1/auth/login", map[string]any{"username": username, "password": password}, nil, "")
	if data, ok := payload["data"].(map[string]any); ok {
		if token, ok := data["accessToken"].(string); ok {
			return token
		}
	}
	return ""
}

// seedEnsureAdmin 首次启动（库中无用户）时创建管理员；已有用户则跳过。
func seedEnsureAdmin(base string) bool {
	c := &seedClient{base: base}
	payload := c.get("/api/v1/auth/setup")
	data, _ := payload["data"].(map[string]any)
	if data == nil {
		return false
	}
	if needs, _ := data["needsSetup"].(bool); !needs {
		return true
	}
	user := envOr("ADMIN_USER", "admin")
	pass := envOr("ADMIN_PASSWORD", "Admin@123456")
	resp := c.call("POST", "/api/v1/auth/register", map[string]any{
		"username": user, "password": pass, "nickname": "平台管理员"}, nil, "")
	code, _ := resp["code"].(float64)
	return code == 0 || (code >= 200 && code < 300)
}

// seedDataOf 取 payload["data"]（list 或任意形态）。
func seedDataOf(payload map[string]any) any { return payload["data"] }

// seedListLen 统计 data 形态下的行数（list / 数组 / total）。
// seedIDString 安全取 id（接口可能回字符串或数字）。
func seedIDString(v any) string {
	switch t := v.(type) {
	case string:
		return t
	case float64:
		return strconv.FormatFloat(t, 'f', -1, 64)
	}
	return ""
}

func seedListLen(v any) int {
	switch t := v.(type) {
	case []any:
		return len(t)
	case map[string]any:
		if total, ok := t["total"].(float64); ok {
			return int(total)
		}
		if list, ok := t["list"].([]any); ok {
			return len(list)
		}
	}
	return 0
}

// seedVerify 逐项回读核对（T-20 切片 4 由 seed_verify.py 等价迁移）。
func seedVerify(c *seedClient, report map[string]any, count int) []seedCheck {
	var checks []seedCheck
	f := "/api/v1/projects/trade/functional"
	perf := "/api/v1/projects/trade/performance"
	add := func(feature, detail string, ok bool) { checks = append(checks, seedCheck{feature, detail, ok}) }
	cnt := func(path string) int { return seedListLen(seedDataOf(c.get(path))) }

	// 本次是**新灌**还是**跳过已有项目**：新灌时按 count 严格核对；跳过时退回宽松基线。
	_, seeded := report["用例"]
	expectCases, expectDefects, expectWalls, expectTodos := 6, 6, 4, 5
	if seeded {
		expectCases, expectDefects, expectWalls, expectTodos = count, count, count, count
	}

	cases := cnt(f + "/cases")
	add("用例管理", fmt.Sprintf("%d 条用例", cases), cases >= expectCases)
	defects := cnt(f + "/defects")
	add("缺陷管理", fmt.Sprintf("%d 条缺陷", defects), defects >= expectDefects)
	plans := cnt(f + "/plans")
	add("测试计划", fmt.Sprintf("%d 个计划", plans), plans >= 2)
	docs := cnt(f + "/docs")
	add("项目文档", fmt.Sprintf("%d 篇（含 5 种类型）", docs), docs >= 5)
	tree, _ := seedDataOf(c.get(f + "/docs/tree")).([]any)
	nested := 0
	for _, row := range tree {
		if m, ok := row.(map[string]any); ok {
			if _, has := m["parentId"]; has {
				nested++
			}
		}
	}
	add("文档树", fmt.Sprintf("%d 篇 / %d 篇挂在父文档下", len(tree), nested), len(tree) >= 5 && nested >= 1)
	personal := seedListLen(seedDataOf(c.get("/api/v1/me/docs/tree")))
	add("个人文档", fmt.Sprintf("%d 篇", personal), personal >= 1)
	add("运维中心", fmt.Sprintf("%d 台机器 / %d 个编排", cnt("/api/v1/ops/resources/machines"), cnt("/api/v1/ops/resources/pipelines")),
		cnt("/api/v1/ops/resources/machines") >= 1 && cnt("/api/v1/ops/resources/pipelines") >= 1)
	walls := seedListLen(seedDataOf(c.get(f + "/notes")))
	add("便签墙", fmt.Sprintf("%d 张便签", walls), walls >= expectWalls)
	canvases := seedListLen(seedDataOf(c.get(f + "/canvases")))
	add("便签墙（多画布）", fmt.Sprintf("%d 个便签墙", canvases), canvases >= 2)
	drew := false
	if arr, ok := seedDataOf(c.get(f + "/canvases")).([]any); ok {
		for _, row := range arr {
			m, _ := row.(map[string]any)
			id := seedIDString(m["id"])
			if id == "" {
				continue
			}
			if sm, ok := seedDataOf(c.get(f + "/canvases/" + id + "/strokes")).(map[string]any); ok {
				if arr2, ok := sm["strokes"].([]any); ok && len(arr2) > 0 {
					drew = true
				}
			}
		}
	}
	detail := "没有笔迹"
	if drew {
		detail = "画布上有笔迹"
	}
	add("手绘（并入便签墙）", detail, drew)
	projCanvases, _ := seedDataOf(c.get(f + "/project-canvases")).([]any)
	nestedC := 0
	for _, row := range projCanvases {
		if m, ok := row.(map[string]any); ok {
			if _, has := m["workType"]; has {
				nestedC++
			}
		}
	}
	add("项目便签墙（只读聚合）", fmt.Sprintf("%d 个画布 / %d 个带工作类型", len(projCanvases), nestedC),
		len(projCanvases) >= 1 && nestedC >= 1)
	add("挡板工具", fmt.Sprintf("%d 个外部挡板服务", cnt("/api/v1/mock-services")), cnt("/api/v1/mock-services") >= 1)
	pn := seedListLen(seedDataOf(c.get("/api/v1/me/notes")))
	add("个人便签", fmt.Sprintf("%d 张便签", pn), pn >= 3)
	board, _ := seedDataOf(c.get(f + "/board")).(map[string]any)
	lanes, _ := board["lanes"].([]any)
	todos := 0
	for _, lane := range lanes {
		if m, ok := lane.(map[string]any); ok {
			if arr, ok := m["todos"].([]any); ok {
				todos += len(arr)
			}
		}
	}
	add("看板", fmt.Sprintf("%d 个阶段 / %d 张卡片", len(lanes), todos), todos >= expectTodos)
	add("测试场景", fmt.Sprintf("%d 个场景", cnt(perf+"/scenarios")), cnt(perf+"/scenarios") >= 1)
	add("测试记录", fmt.Sprintf("%d 条执行", cnt(perf+"/executions")), cnt(perf+"/executions") >= 1)
	add("监控配置", fmt.Sprintf("%d 台被监控机", seedListLen(seedDataOf(c.get(perf + "/monitors")))),
		seedListLen(seedDataOf(c.get(perf+"/monitors"))) >= 1)
	add("执行机", fmt.Sprintf("%d 个节点", cnt("/api/v1/nodes")), cnt("/api/v1/nodes") >= 1)
	add("通知渠道", fmt.Sprintf("%d 个渠道", cnt("/api/v1/notification-channels")), cnt("/api/v1/notification-channels") >= 1)
	return checks
}

type seedCheck struct {
	Feature string
	Detail  string
	OK      bool
}

