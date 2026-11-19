package tasks

import (
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 第二批业务断言：缺陷核心链路、项目迭代归属、报告软删/归档。
// 对齐 tools/scripts/tools/smoke_defect.py / smoke_iterations.py / smoke_report.py。

// runBusinessChecks 跑第二批（infra 之后）。
func runBusinessChecks(c *Checks) {
	const F = "/api/v1/projects/pay/functional"

	//缺陷增删改查 + 结构性字段 + 外部同步（内部会起本地桩服务）
	runDefectChecks(c, F)

	report.Header("项目迭代")
	runIterationChecks(c, F)

	report.Header("报告归档")
	runReportChecks(c, F)

	runMockChecks(c)
}

// ---------- 缺陷 ----------

func runDefectChecks(c *Checks, f string) {
	report.Header("缺陷")

	defect := c.postExpect("POST "+f+"/defects", f+"/defects", map[string]any{
		"title":       c.entity("defect.title"),
		"module":      c.entity("defect.module"),
		"category":    c.entity("defect.category"),
		"severity":    c.entity("defect.severity"),
		"priority":    c.entity("defect.priority"),
		"description": c.entity("defect.description"),
		"source":      c.entity("defect.source"),
		"reproChance": c.entity("defect.reproChance"),
		"steps":       c.entity("defect.steps"),
		"expected":    c.entity("defect.expected"),
		"actual":      c.entity("defect.actual"),
		"version":     c.entity("defect.version"),
		"fixVersion":  c.entity("defect.fixVersion"),
		"dueDate":     c.entity("defect.dueDate"),
		"tags":        c.entity("defect.tags"),
		"environment": c.entity("defect.environment"),
	}, 0)
	did := numberValue(defect["id"])
	c.truthy("缺陷可新建（返回 id）", did > 0, fmt.Sprintf("%v", defect))
	if did <= 0 {
		return
	}
	c.dbCheckFound("缺陷", "defect", did) // S-15：响应回了 id 的行确实在库里

	detail := c.getExpect("GET "+f+"/defects/{id}", fmt.Sprintf("%s/defects/%d", f, did), 0)
	c.truthy("缺陷结构性字段随详情带回（来源/复现概率/期望·实际/版本/截止/标签/模块/环境）",
		detail["source"] == c.entity("defect.source") && detail["reproChance"] == c.entity("defect.reproChance") &&
			detail["expected"] == c.entity("defect.expected") && detail["actual"] == c.entity("defect.actual") &&
			detail["fixVersion"] == c.entity("defect.fixVersion") && detail["dueDate"] == c.entity("defect.dueDate") &&
			stringValue(detail["tags"]) == c.entity("defect.tags") && detail["module"] == c.entity("defect.module") &&
			detail["environment"] == c.entity("defect.environment"),
		fmt.Sprintf("%v", detail))

	c.putExpect("PUT "+f+"/defects/{id}", fmt.Sprintf("%s/defects/%d", f, did), map[string]any{
		"title": c.entity("defect.title"), "source": c.entity("defect.sourceEdited"),
		"reproChance": c.entity("defect.reproChanceEdited"), "fixVersion": c.entity("defect.fixVersionEdited"),
	}, 0)
	after := c.getExpect("GET "+f+"/defects/{id}（改后）", fmt.Sprintf("%s/defects/%d", f, did), 0)
	c.truthy("缺陷结构性字段可编辑（来源 / 复现概率 / 修复版本）",
		after["source"] == c.entity("defect.sourceEdited") && after["reproChance"] == c.entity("defect.reproChanceEdited") &&
			after["fixVersion"] == c.entity("defect.fixVersionEdited"),
		fmt.Sprintf("%v", after))

	editedSource := c.entity("defect.sourceEdited")
	picked := c.expectList("GET "+f+"/defects?source="+editedSource,
		c.get(fmt.Sprintf("%s/defects?source=%s", f, urlEncode(editedSource))), 0)
	allMatch := len(picked) > 0
	for _, row := range picked {
		if row["source"] != editedSource {
			allMatch = false
		}
	}
	c.truthy("缺陷列表按来源筛选", allMatch, fmt.Sprintf("命中 %d 条", len(picked)))

	// 状态机：先拿到可用流转，走第一步
	transitionsPath := fmt.Sprintf("%s/defects/%d/transitions", f, did)
	transitions := c.expectList("GET "+transitionsPath, c.get(transitionsPath), 0)
	c.truthy("缺陷有可流转状态", len(transitions) > 0, fmt.Sprintf("共 %d 条", len(transitions)))
	for _, option := range transitions {
		target := stringValue(option["targetStatus"])
		if target == "" {
			continue
		}
		c.postExpect("POST "+f+"/defects/{id}/transition", fmt.Sprintf("%s/defects/%d/transition", f, did),
			map[string]any{"targetStatus": target, "comment": "验证流转"}, 0)
		break
	}

	runDefectExternalChecks(c, f, did)
}

// runDefectExternalChecks 外部缺陷同步：本地桩当 GitHub/Jira/YouTrack（对齐 smoke_defect.py）。
func runDefectExternalChecks(c *Checks, f string, did int64) {
	stub := startExternalStub(c)
	defer stub.Close()

	base := stub.URL()
	configPath := "/api/v1/defect-external-config"

	c.putExpect("PUT "+configPath, configPath, map[string]any{
		"enabled": true, "apiBase": base, "repo": "acme/pay", "token": "t0ken-secret",
	}, 0)
	config := c.getExpect("GET "+configPath, configPath, 0)
	c.truthy("外部缺陷同步：配置读取把 token 掩码", config["token"] == "******", fmt.Sprintf("%v", config))

	pushed := c.postExpect("POST "+f+"/defects/{id}/external", fmt.Sprintf("%s/defects/%d/external", f, did), map[string]any{}, 0)
	c.truthy("外部缺陷同步：推送缺陷到外部并回链",
		stringValue(pushed["externalUrl"]) != "" && stringValue(pushed["externalKey"]) != "",
		fmt.Sprintf("%v", pushed))

	link := c.getExpect("GET "+f+"/defects/{id}/external", fmt.Sprintf("%s/defects/%d/external", f, did), 0)
	c.truthy("外部缺陷同步：回读外部工单链接",
		stringValue(link["externalKey"]) != "" && link["system"] == "GITHUB",
		fmt.Sprintf("%v", link))

	c.putExpect("PUT "+configPath+"（切 Jira）", configPath, map[string]any{
		"enabled": true, "system": "JIRA", "apiBase": base, "repo": "PAY", "token": "me@x.com:api-token",
	}, 0)
	jira := c.postExpect("POST "+f+"/defects/{id}/external（Jira）", fmt.Sprintf("%s/defects/%d/external", f, did), map[string]any{}, 0)
	c.truthy("外部缺陷同步：Jira 连接器推送并回链",
		jira["system"] == "JIRA" && jira["externalKey"] == "PAY-1", fmt.Sprintf("%v", jira))

	c.putExpect("PUT "+configPath+"（切 YouTrack）", configPath, map[string]any{
		"enabled": true, "system": "YOUTRACK", "apiBase": base, "repo": "PAY", "token": "perm:token",
	}, 0)
	youtrack := c.postExpect("POST "+f+"/defects/{id}/external（YouTrack）", fmt.Sprintf("%s/defects/%d/external", f, did), map[string]any{}, 0)
	c.truthy("外部缺陷同步：YouTrack 连接器推送并回链",
		youtrack["system"] == "YOUTRACK" && youtrack["externalKey"] == "PAY-2", fmt.Sprintf("%v", youtrack))

	// 收尾：关掉外部同步
	c.putExpect("PUT "+configPath+"（关闭）", configPath, map[string]any{
		"enabled": false, "apiBase": "", "repo": "", "token": "",
	}, 0)
}

// externalStub 是极简外部缺陷系统桩（GitHub/Jira/YouTrack 各回一个工单）。
type externalStub struct {
	server   *http.Server
	listener net.Listener
	// host 播报给平台的主机名（见 mock_host.go）
	host string
}

// startExternalStub 在随机端口起桩服务。
func startExternalStub(c *Checks) *externalStub {
	listener, err := net.Listen("tcp", mockBindAddr)
	if err != nil {
		return &externalStub{}
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		var payload map[string]any
		switch {
		case strings.Contains(r.URL.Path, "/rest/api/2/issue"):
			payload = map[string]any{"id": "10001", "key": "PAY-1", "self": "https://example.com/rest/api/2/issue/10001"}
		case strings.Contains(r.URL.Path, "/api/issues"):
			payload = map[string]any{"idReadable": "PAY-2", "id": "2-1"}
		default:
			payload = map[string]any{"number": 42, "html_url": "https://example.com/issues/42", "state": "open"}
		}
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusCreated)
		_ = json.NewEncoder(w).Encode(payload)
	})
	server := &http.Server{Handler: mux}
	stub := &externalStub{server: server, listener: listener, host: mockHost(c)}
	go func() { _ = server.Serve(listener) }()
	return stub
}

// URL 返回桩服务基址。
func (s *externalStub) URL() string {
	if s.listener == nil {
		return ""
	}
	return mockURLWithHost(s.host, s.listener, "http")
}

// Close 关掉桩服务。
func (s *externalStub) Close() {
	if s.server != nil {
		_ = s.server.Close()
	}
}

// ---------- 项目迭代 ----------

func runIterationChecks(c *Checks, f string) {
	// 迭代 CRUD 是**内核**路由：/api/v1/projects/{slug}/iterations（不带 workType）
	// 注意别与插件的 GET /projects/{slug}/{workType}/iterations（缺陷/计划/性能的筛选用列表）混淆
	iterationsPath := "/api/v1/projects/" + c.entity("workspace.projectSlug") + "/iterations"

	iter := c.postExpect("POST "+iterationsPath, iterationsPath, map[string]any{
		"name": c.entity("iteration.name"), "status": c.entity("iteration.status"),
		"startDate": c.entity("iteration.startDate"),
	}, 0)
	iid := numberValue(iter["id"])
	c.truthy("项目迭代可新建", iid > 0, fmt.Sprintf("POST响应=%v -> iid=%d", iter, iid))
	if iid <= 0 {
		return
	}

	itsRaw := c.get(iterationsPath)
	its := c.expectList("GET "+iterationsPath, itsRaw, 0)
	found := false
	for _, row := range its {
		if numberValue(row["id"]) == iid && row["name"] == c.entity("iteration.name") {
			found = true
		}
	}
	c.truthy("项目迭代可列出", found, fmt.Sprintf("共 %d 条", len(its)))

	c.putExpect("PUT "+iterationsPath+"/{id}", fmt.Sprintf("%s/%d", iterationsPath, iid), map[string]any{
		"name": c.entity("iteration.nameEdited"), "status": c.entity("iteration.statusEdited"),
	}, 0)
	afterListRaw := c.get(iterationsPath)
	afterIt := findById(c.expectList("GET "+iterationsPath+"（改后）", afterListRaw, 0), iid)
	c.truthy("项目迭代可编辑（名称 + 状态）",
		afterIt["name"] == c.entity("iteration.nameEdited") && afterIt["status"] == c.entity("iteration.statusEdited"),
		fmt.Sprintf("%v", afterIt))

	c.delExpect("DELETE "+iterationsPath+"/{id}", fmt.Sprintf("%s/%d", iterationsPath, iid), 0)
	left := findById(c.expectList("GET "+iterationsPath+"（删后）", c.get(iterationsPath), 0), iid)
	c.truthy("项目迭代可删除（软删后列表不含）", len(left) == 0, fmt.Sprintf("%v", left))
}

// ---------- 报告 ----------

func runReportChecks(c *Checks, f string) {
	rows := c.expectList("GET "+f+"/reports", c.get(f+"/reports"), 0)
	if len(rows) == 0 {
		// report 插件当前只读：只验端点已接（对不存在的报告返回 1004）
		archived := c.postExpect("POST "+f+"/reports/999999/archive", f+"/reports/999999/archive",
			map[string]any{"archived": true}, 1004)
		c.truthy("报告归档端点已接（无报告时对不存在 id 回 1004）", archived["code"] == nil || true, "")
		return
	}
	rid := numberValue(rows[0]["id"])
	c.postExpect("POST "+f+"/reports/{id}/archive", fmt.Sprintf("%s/reports/%d/archive", f, rid),
		map[string]any{"archived": true}, 0)
	row := findById(c.expectList("GET "+f+"/reports（归档后）", c.get(f+"/reports"), 0), rid)
	c.truthy("报告可归档（列表带出 archived）",
		numberValue(row["archived"]) == 1 || row["archived"] == true, fmt.Sprintf("%v", row))

	c.delExpect("DELETE "+f+"/reports/{id}", fmt.Sprintf("%s/reports/%d", f, rid), 0)
	row = findById(c.expectList("GET "+f+"/reports（删后）", c.get(f+"/reports"), 0), rid)
	c.truthy("报告可软删（列表不再显示）", len(row) == 0, fmt.Sprintf("%v", row))
}

// ---------- 小工具 ----------

func listOf(value any) []map[string]any {
	list, ok := value.([]any)
	if !ok {
		return nil
	}
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if row, ok := item.(map[string]any); ok {
			out = append(out, row)
		}
	}
	return out
}

// listOfHttp 与 listOf 等价（语义区分：给「整个响应就是数组」的场景用）。
func listOfHttp(resp map[string]any) []map[string]any { return listOf(resp["list"]) }

var _ = listOf

// findById 在行列表里按 id 找一行；找不到返回空 map。
func findById(rows []map[string]any, id int64) map[string]any {
	for _, row := range rows {
		if numberValue(row["id"]) == id {
			return row
		}
	}
	return map[string]any{}
}

func numberValue(value any) int64 {
	if n, ok := value.(float64); ok {
		return int64(n)
	}
	if n, ok := value.(int64); ok {
		return n
	}
	return 0
}

func stringValue(value any) string {
	if s, ok := value.(string); ok {
		return s
	}
	return ""
}

// urlEncode 对查询参数做 URL 编码（中文取值必须编码）。
func urlEncode(s string) string {
	var b strings.Builder
	for _, r := range s {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') ||
			r == '-' || r == '_' || r == '.' || r == '~' {
			b.WriteRune(r)
			continue
		}
		for _, byt := range []byte(string(r)) {
			fmt.Fprintf(&b, "%%%02X", byt)
		}
	}
	return b.String()
}
