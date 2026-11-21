package tasks

import (
	"encoding/json"
	"fmt"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 第七批业务断言：运维中心（ops 插件）——全平台级路径，不带项目前缀。
// S-309 R5-2：旧 CRUD 端点（nodes/actions/pipelines/pools 的 POST/PUT/DELETE 与旧列表）
// 已删除，检查全部改走统一资源 API /ops/resources/{plural}；
// 运行时面保留：POST /ops/pipelines/{id}/run（执行入口）、GET/DELETE /ops/runs/{runId}、
// POST /ops/agent/claim|result（agent PULL 协议）、GET /api/v1/public/artifacts/{token}。
//
// 资源语义（实测定案）：重名建 → code 1001（消息含「已存在」）；读不存在 → 1004；删 → code 0。

// reuseMachineByName（S-286 沿袭）：按名找机器资源，找到就复用（幂等）；找不到才登记。
func reuseMachineByName(c *Checks, name string, spec map[string]any) int64 {
	for _, row := range c.expectList("GET /ops/resources/machines（找 "+name+"）", c.get("/api/v1/ops/resources/machines"), 0) {
		if stringValue(row["name"]) == name {
			id := numberValue(row["id"])
			// 幂等复用也要对齐**期望 spec**（上一轮建的机器可能缺新字段，如 localExec）——调和到最新
			c.patchExpect("PATCH /ops/resources/machines/{name}（复用对齐 spec）",
				"/api/v1/ops/resources/machines/"+name, map[string]any{"spec": spec}, 0)
			return id
		}
	}
	created := c.postExpect("POST /ops/resources/machines（"+name+"）", "/api/v1/ops/resources/machines",
		map[string]any{"name": name, "spec": spec}, 0)
	return numberValue(created["id"])
}

// runOpsChecks 跑第七批。
func runOpsChecks(c *Checks) {
	report.Header("运维中心")

	// 机器全部显式登记，**不自动种入「平台本机」**——要执行就得先登记目标
	machines := c.expectList("GET /ops/resources/machines", c.get("/api/v1/ops/resources/machines"), 0)
	c.truthy("机器列表可查（统一资源 API）",
		true, fmt.Sprintf("共 %d 台", len(machines)))

	// 两类节点，用途不同：LOCAL 编排链路同步执行；REMOTE 验 agent 分发链路。
	// S-286：非 fresh 复跑按名复用（上次登记的机器还在——幂等优先）
	localID := reuseMachineByName(c, c.entity("ops.localNodeName"), map[string]any{
		"address": c.entity("ops.localNodeAddress"), "deviceType": "平台本机",
		"tags": c.entity("ops.localNodeTags"), "status": "ONLINE", "localExec": true})
	c.truthy("本机可登记（Machine 资源）", localID > 0, fmt.Sprintf("id=%d", localID))

	remoteID := reuseMachineByName(c, c.entity("ops.remoteHostName"), map[string]any{
		"address": c.entity("ops.nodeName"), "deviceType": "执行机",
		"tags": c.entity("ops.nodeName"), "status": "ONLINE"})
	c.truthy("执行机可登记（Machine 资源）", remoteID > 0, fmt.Sprintf("id=%d", remoteID))

	// 错误码（资源 API 实测口径）：重名 1001 / 不存在 1004。
	c.postExpect("POST /ops/resources/machines（重名→1001）", "/api/v1/ops/resources/machines", map[string]any{
		"name": c.entity("ops.remoteHostName"), "spec": map[string]any{"address": "127.0.0.1"},
	}, 1001)
	c.getExpect("GET /ops/resources/machines/{name}（不存在→1004）",
		"/api/v1/ops/resources/machines/no-such-machine-xyz", 1004)

	// 动作库：三种用途的命令模板——ActionTemplate 资源
	action := c.postExpect("POST /ops/resources/actiontemplates", "/api/v1/ops/resources/actiontemplates", map[string]any{
		"name": c.entity("ops.toolName"),
		"spec": map[string]any{"kind": c.entity("ops.toolKind"), "command": c.entity("ops.toolCommand"), "interpreter": "SHELL",
			"params": []any{map[string]any{"name": c.entity("ops.toolParamName")}}},
	}, 0)
	actionID := numberValue(action["id"])
	c.truthy("动作可新建（ActionTemplate 资源）", actionID > 0, fmt.Sprintf("%v", action))

	c.getExpect("GET /ops/resources/actiontemplates/{name}（不存在→1004）",
		"/api/v1/ops/resources/actiontemplates/no-such-action-xyz", 1004)

	// 详情 + 编辑：路由与落库都要验（曾经漏注册 GET /actions/{id} 而没人发现）
	if actionID > 0 {
		detail := c.getExpect("GET /ops/resources/actiontemplates/{name}",
			"/api/v1/ops/resources/actiontemplates/"+c.entity("ops.toolName"), 0)
		c.truthy("动作详情可读（spec 含命令）",
			strings.Contains(stringValue(detail["spec"]), c.entity("ops.toolCommand")),
			fmt.Sprintf("%v", detail["spec"]))
		c.patchExpect("PATCH /ops/resources/actiontemplates/{name}", "/api/v1/ops/resources/actiontemplates/"+c.entity("ops.toolName"),
			map[string]any{"spec": map[string]any{"kind": c.entity("ops.toolKind"),
				"command": c.entity("ops.stepOneCommand"), "interpreter": "SHELL"}}, 0)
		edited := c.getExpect("GET /ops/resources/actiontemplates/{name}（改后）",
			"/api/v1/ops/resources/actiontemplates/"+c.entity("ops.toolName"), 0)
		c.truthy("动作可编辑（PATCH 覆盖 spec）",
			strings.Contains(stringValue(edited["spec"]), c.entity("ops.stepOneCommand")),
			fmt.Sprintf("%v", edited["spec"]))
	}

	if localID > 0 && actionID > 0 {
		runOpsPipelineChecks(c, localID, actionID)
	}
	runOpsFreeStepChecks(c, localID)
	if remoteID > 0 && actionID > 0 {
		runOpsAgentChecks(c, remoteID)
	}

	report.Header("资源池")
	for _, row := range c.expectList("GET /ops/resources/pools（清旧）", c.get("/api/v1/ops/resources/pools"), 0) {
		if stringValue(row["name"]) == "冒烟资源池" {
			c.delExpect("DELETE 旧同名资源池（资源口）",
				"/api/v1/ops/resources/pools/冒烟资源池", 0)
		}
	}
	pool := c.postExpect("POST /ops/resources/pools", "/api/v1/ops/resources/pools", map[string]any{
		"name": "冒烟资源池",
		"spec": map[string]any{"domains": []any{"PERF"}, "form": "CONTAINER", "nodeIds": []any{localID}},
	}, 0)
	poolID := numberValue(pool["id"])
	c.truthy("资源池可新建（返回 id）", poolID > 0, fmt.Sprintf("%v", pool))
	if poolID > 0 {
		poolDetail := c.getExpect("GET /ops/resources/pools/{name}", "/api/v1/ops/resources/pools/冒烟资源池", 0)
		c.truthy("池带成员（spec.nodeIds 一项）",
			strings.Contains(stringValue(poolDetail["spec"]), fmt.Sprintf("%d", localID)),
			fmt.Sprintf("%v", poolDetail["spec"]))
		c.patchExpect("PATCH /ops/resources/pools/{name}（改形态/可见域/成员）",
			"/api/v1/ops/resources/pools/冒烟资源池", map[string]any{
				"spec": map[string]any{"domains": []any{"MOCK"}, "form": "VM", "nodeIds": []any{remoteID}}}, 0)
		poolAfter := c.getExpect("GET /ops/resources/pools/{name}（改后）",
			"/api/v1/ops/resources/pools/冒烟资源池", 0)
		c.truthy("成员整体替换（VM / MOCK / 一项）",
			strings.Contains(stringValue(poolAfter["spec"]), "VM") &&
				strings.Contains(stringValue(poolAfter["spec"]), "MOCK") &&
				strings.Contains(stringValue(poolAfter["spec"]), fmt.Sprintf("%d", remoteID)),
			fmt.Sprintf("%v", poolAfter["spec"]))
		c.delExpect("DELETE /ops/resources/pools/{name}（清场）", "/api/v1/ops/resources/pools/冒烟资源池", 0)
	}
	c.postExpect("POST /ops/resources/pools（空名）→1001", "/api/v1/ops/resources/pools",
		map[string]any{"name": ""}, 1001)

	runOpsArtifactChecks(c)
}

// runOpsPipelineChecks 编排全线：建编排资源（两步）→ 执行（保留的运行时入口）→ 运行明细 → 运行历史。
func runOpsPipelineChecks(c *Checks, localID, actionID int64) {
	report.Header("编排")

	pipeline := c.postExpect("POST /ops/resources/pipelines", "/api/v1/ops/resources/pipelines", map[string]any{
		"name": c.entity("ops.pipeline"),
		"spec": map[string]any{"description": c.entity("ops.pipelineDescription"),
			"steps": []any{
				map[string]any{"seq": 1, "actionId": actionID, "nodeId": localID,
					"timeoutSec": c.entityInt("ops.stepTimeoutSec"),
					"params":     map[string]any{c.entity("ops.toolParamName"): c.entity("ops.toolRunOutput")}},
				map[string]any{"seq": 2, "actionId": actionID, "nodeId": localID,
					"timeoutSec": c.entityInt("ops.stepTimeoutSec"),
					"params":     map[string]any{c.entity("ops.toolParamName"): c.entity("ops.toolRunOutput")}},
			}},
	}, 0)
	pipelineID := numberValue(pipeline["id"])
	if pipelineID <= 0 {
		return
	}

	empty := c.postExpect("POST /ops/resources/pipelines（空步骤）", "/api/v1/ops/resources/pipelines", map[string]any{
		"name": c.entity("ops.pipeline") + "-empty", "spec": map[string]any{"steps": []any{}},
	}, 0)
	if emptyID := numberValue(empty["id"]); emptyID > 0 {
		c.postExpect("POST /ops/pipelines/{id}/run（空编排→1001）",
			fmt.Sprintf("/api/v1/ops/pipelines/%d/run", emptyID), map[string]any{}, 1001)
		c.delExpect("DELETE /ops/resources/pipelines/{name}（收尾空编排）",
			"/api/v1/ops/resources/pipelines/"+c.entity("ops.pipeline")+"-empty", 0)
	}
	c.postExpect("POST /ops/pipelines/{id}/run（编排不存在→1004）",
		"/api/v1/ops/pipelines/999999/run", map[string]any{}, 1004)
	c.getExpect("GET /ops/runs/{runId}（不存在→1004）",
		"/api/v1/ops/runs/999999", 1004)

	executed := c.postExpect("POST /ops/pipelines/{id}/run（执行入口保留）",
		fmt.Sprintf("/api/v1/ops/pipelines/%d/run", pipelineID), map[string]any{}, 0)
	runID := numberValue(executed["runId"])
	c.truthy("编排可执行并回传 runId", runID > 0, fmt.Sprintf("%v", executed))

	detail := c.getExpect("GET /ops/runs/{runId}", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	results := stepsOf(detail["results"])
	allOK := len(results) == 2
	for _, step := range results {
		if step["status"] != "SUCCESS" {
			allOK = false
		}
	}
	echoed := c.entity("ops.stepOneCommand")
	if _, tail, ok := strings.Cut(echoed, " "); ok {
		echoed = tail
	}
	c.truthy("编排按步执行并记录输出（两步都成功）",
		executed["status"] == "SUCCESS" && allOK &&
			strings.Contains(stringValue(firstOrNil(results)["output"]), echoed),
		fmt.Sprintf("status=%v steps=%d out=%q", executed["status"], len(results),
			stringValue(firstOrNil(results)["output"])))

	runs := c.expectList("GET /ops/resources/runs（运行历史）",
		c.get("/api/v1/ops/resources/runs"), 0)
	runHistory := 0
	for _, row := range runs {
		if strings.Contains(stringValue(row["spec"]), fmt.Sprintf("\"pipelineId\":%d", pipelineID)) {
			runHistory++
		}
	}
	c.truthy("编排运行历史可查（Run 资源）", runHistory >= 1, fmt.Sprintf("共 %d 次", runHistory))

	// ── S-309 R3-4：统一资源 API 可见性——编排/动作/运行三类都经 /ops/resources/{plural} 读一遍 ──
	resPipelines := c.expectList("GET /ops/resources/pipelines（资源可见）",
		c.get("/api/v1/ops/resources/pipelines"), 0)
	resPipe := findWhere(resPipelines, func(row map[string]any) bool {
		return stringValue(row["name"]) == c.entity("ops.pipeline")
	})
	c.truthy("编排以 Pipeline 资源落位（统一 API 可见）", resPipe != nil,
		fmt.Sprintf("共 %d 条编排资源", len(resPipelines)))
	if resPipe != nil {
		c.truthy("编排资源 spec.steps 含动作引用（JSON 串落位）",
			strings.Contains(strings.ReplaceAll(stringValue(resPipe["spec"]), "\\\"", "\""), fmt.Sprintf("\"actionId\":%d", actionID)),
			"")
	}
	resRuns := c.expectList("GET /ops/resources/runs（运行可见）",
		c.get("/api/v1/ops/resources/runs"), 0)
	runSeen := false
	for _, row := range resRuns {
		if strings.Contains(stringValue(row["spec"]), fmt.Sprintf("\"pipelineId\":%d", pipelineID)) {
			runSeen = true
		}
	}
	c.truthy("运行以 Run 资源落位（统一 API 可见）", runSeen,
		fmt.Sprintf("共 %d 条运行资源", len(resRuns)))
	resActions := c.expectList("GET /ops/resources/actiontemplates（动作可见）",
		c.get("/api/v1/ops/resources/actiontemplates"), 0)
	c.truthy("动作以 ActionTemplate 资源落位（统一 API 可见）", len(resActions) >= 1,
		fmt.Sprintf("共 %d 条动作资源", len(resActions)))
	// 失败语义：命令非零退出 → 该步 FAILED，且默认 STOP 让后续步骤 SKIPPED
	bad := c.postExpect("POST /ops/resources/actiontemplates（必失败）", "/api/v1/ops/resources/actiontemplates", map[string]any{
		"name": c.entity("ops.badActionName"),
		"spec": map[string]any{"kind": "COMMAND", "command": c.entity("ops.retryCommand"), "interpreter": "SHELL"},
	}, 0)
	badID := numberValue(bad["id"])
	if badID > 0 {
		failPipe := c.postExpect("POST /ops/resources/pipelines（失败编排）", "/api/v1/ops/resources/pipelines", map[string]any{
			"name": "冒烟-失败编排",
			"spec": map[string]any{"steps": []any{
				map[string]any{"seq": 1, "actionId": badID, "nodeId": localID, "onError": "STOP"},
				map[string]any{"seq": 2, "actionId": actionID, "nodeId": localID},
			}},
		}, 0)
		if failID := numberValue(failPipe["id"]); failID > 0 {
			failRun := c.postExpect("POST /ops/pipelines/{id}/run（失败）",
				fmt.Sprintf("/api/v1/ops/pipelines/%d/run", failID), map[string]any{}, 0)
			failDetail := c.getExpect("GET /ops/runs/{runId}（失败）",
				fmt.Sprintf("/api/v1/ops/runs/%d", numberValue(failRun["runId"])), 0)
			failSteps := stepsOf(failDetail["results"])
			c.truthy("步骤失败且 STOP 让后续步骤跳过",
				failRun["status"] == "FAILED" &&
					stepAt(failSteps, 0)["status"] == "FAILED" &&
					stepAt(failSteps, 1)["status"] == "SKIPPED",
				fmt.Sprintf("status=%v steps=%d", failRun["status"], len(failSteps)))
		}
		c.delExpect("DELETE /ops/resources/actiontemplates/{name}",
			"/api/v1/ops/resources/actiontemplates/"+c.entity("ops.badActionName"), 0)
	}
}

// runOpsAgentChecks 执行机 PULL 通道：远程步骤先落 PENDING，agent 领取后回传，运行才收敛。
// （agent 协议端点保留：POST /ops/agent/claim|result——运行时面，非 CRUD 页面）
func runOpsAgentChecks(c *Checks, remoteID int64) {
	report.Header("执行机通道")

	action := c.postExpect("POST /ops/resources/actiontemplates（远程用）", "/api/v1/ops/resources/actiontemplates", map[string]any{
		"name": c.entity("ops.remoteActionName"),
		"spec": map[string]any{"kind": "COMMAND", "command": c.entity("ops.stepOneCommand"), "interpreter": "SHELL"},
	}, 0)
	actionID := numberValue(action["id"])
	if actionID <= 0 {
		return
	}

	// 心跳：agent 上线即把自己这台机器置 ONLINE
	c.postExpect("POST /ops/agent/claim（心跳）", "/api/v1/ops/agent/claim",
		map[string]any{"nodeId": remoteID}, 0)
	machines := c.expectList("GET /ops/resources/machines（心跳后）", c.get("/api/v1/ops/resources/machines"), 0)
	me := findWhere(machines, func(row map[string]any) bool { return numberValue(row["id"]) == remoteID })
	c.truthy("agent 领取即使无活也刷新机器在线状态",
		strings.Contains(stringValue(me["status"]), "ONLINE"),
		fmt.Sprintf("status=%v", me["status"]))

	pipe := c.postExpect("POST /ops/resources/pipelines（远程编排）", "/api/v1/ops/resources/pipelines", map[string]any{
		"name": "冒烟-远程编排",
		"spec": map[string]any{"steps": []any{
			map[string]any{"seq": 1, "actionId": actionID, "nodeId": remoteID,
				"timeoutSec": c.entityInt("ops.stepTimeoutSec")},
		}},
	}, 0)
	pipeID := numberValue(pipe["id"])
	if pipeID <= 0 {
		return
	}

	run := c.postExpect("POST /ops/pipelines/{id}/run（远程）",
		fmt.Sprintf("/api/v1/ops/pipelines/%d/run", pipeID), map[string]any{}, 0)
	runID := numberValue(run["runId"])
	c.truthy("远程步骤下发后运行保持 RUNNING（等回传）", run["status"] == "RUNNING",
		fmt.Sprintf("status=%v", run["status"]))

	detail := c.getExpect("GET /ops/runs/{runId}（远程）", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	step := stepAt(stepsOf(detail["results"]), 0)
	seq := numberValue(step["seq"])
	c.truthy("远程步骤落 PENDING 并带上 runId", step["status"] == "PENDING" && step["nodeId"] != nil,
		fmt.Sprintf("status=%v", step["status"]))

	// 身份桥（S-95）：真实 agent 报的是执行机注册的 id，与 Machine 资源 id 不同空间——
	// 故按节点名把身份对到同名机器。nodeId 故意给不存在的值，只靠 nodeName 认领。
	bridged := c.postExpect("POST /ops/agent/claim（按名认领）", "/api/v1/ops/agent/claim",
		map[string]any{"nodeId": 987654321, "nodeName": c.entity("ops.remoteHostName")}, 0)
	c.truthy("身份桥：仅凭节点名也能认领该机器的远程步骤（executor id ≠ 资源 id）",
		bridged["claimed"] == true, fmt.Sprintf("%v", bridged))

	// agent 回传：整次运行才收敛
	c.postExpect("POST /ops/agent/result", "/api/v1/ops/agent/result",
		map[string]any{"runId": runID, "seq": seq, "exitCode": 0, "output": c.entity("ops.claimOutput")}, 0)
	after := c.getExpect("GET /ops/runs/{runId}（回传后）", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	c.truthy("回传后步骤 SUCCESS 且运行收敛为 SUCCESS",
		after["status"] == "SUCCESS" && stepAt(stepsOf(after["results"]), 0)["status"] == "SUCCESS",
		fmt.Sprintf("status=%v", after["status"]))

	c.delExpect("DELETE /ops/resources/actiontemplates/{name}（远程）",
		"/api/v1/ops/resources/actiontemplates/"+c.entity("ops.remoteActionName"), 0)
	c.delExpect("DELETE /ops/resources/pipelines/{name}（远程）",
		"/api/v1/ops/resources/pipelines/冒烟-远程编排", 0)
}

// runOpsArtifactChecks 制品：上传（multipart）→ 列表 → 下载（原始字节）→ 删除。
// 制品接口在制品库插件（S-226）；下载口回原始字节（RawBytes，不套 JSON 信封）。
func runOpsArtifactChecks(c *Checks) {
	report.Header("制品库")

	content := []byte(c.entity("ops.artifactContent"))
	resp, err := c.client.UploadMultipart(c.base+"/api/v1/artifacts",
		c.entity("ops.artifactFilename"), content,
		map[string]string{"name": c.entity("ops.artifact"), "version": c.entity("ops.artifactVersion"),
			"category": c.fallback("artifact.uploadCategory", "SMOKE")},
		c.auth())
	if err != nil {
		c.truthy("制品可上传", false, err.Error())
		return
	}
	uploaded := c.expect("POST /api/v1/artifacts（上传 "+c.entity("ops.artifactFilename")+"）", resp, 0)
	artifactID := numberValue(uploaded["id"])
	if artifactID <= 0 {
		return
	}

	artifacts := c.expectList("GET /api/v1/artifacts", c.get("/api/v1/artifacts"), 0)
	item := findWhere(artifacts, func(row map[string]any) bool { return numberValue(row["id"]) == artifactID })
	c.truthy("制品上传后可列出", item["name"] == c.entity("ops.artifact"), fmt.Sprintf("共 %d 个", len(artifacts)))

	code, body, rawErr := c.client.GetRaw(fmt.Sprintf("%s/api/v1/artifacts/%d/download", c.base, artifactID), c.auth())
	c.truthy("制品下载内容一致（原始字节）",
		rawErr == nil && code == 200 && string(body) == string(content),
		fmt.Sprintf("code=%d len=%d err=%v", code, len(body), rawErr))

	detail := c.getExpect("GET /api/v1/artifacts/{id}",
		fmt.Sprintf("/api/v1/artifacts/%d", artifactID), 0)
	c.truthy("制品单体读带回匿名下载令牌",
		len(stringValue(detail["downloadToken"])) == 32, fmt.Sprintf("%v", detail["downloadToken"]))
	c.truthy("制品单体读不下发存储键", detail["storeKey"] == nil, "")

	c.delExpect("DELETE /api/v1/artifacts/{id}", fmt.Sprintf("/api/v1/artifacts/%d", artifactID), 0)
	left := c.expectList("GET /api/v1/artifacts（删后）", c.get("/api/v1/artifacts"), 0)
	c.truthy("制品删除后列表不含",
		findWhere(left, func(row map[string]any) bool { return numberValue(row["id"]) == artifactID })["name"] == nil,
		"")
}

// stepsOf 解析 Run 资源 results（内联 JSON 字符串）成步骤列表。
func stepsOf(raw any) []map[string]any {
	text, ok := raw.(string)
	if !ok || strings.TrimSpace(text) == "" {
		return nil
	}
	var rows []map[string]any
	if err := json.Unmarshal([]byte(text), &rows); err != nil {
		return nil
	}
	return rows
}

// ---------- 小工具（多个批次共用） ----------

func findWhere(rows []map[string]any, match func(map[string]any) bool) map[string]any {
	for _, row := range rows {
		if match(row) {
			return row
		}
	}
	return nil
}

func firstOrNil(rows []map[string]any) map[string]any {
	if len(rows) == 0 {
		return map[string]any{}
	}
	return rows[0]
}

func stepAt(rows []map[string]any, index int) map[string]any {
	if index < 0 || index >= len(rows) {
		return map[string]any{}
	}
	return rows[index]
}
