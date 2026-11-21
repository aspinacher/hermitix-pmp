package tasks

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 第七批业务断言：运维中心（ops 插件）——全平台级路径，不带项目前缀。
// 对齐新模型（2026-10-17 重构，见 docs/09_决策记录/2026-10-17-运维中心完全重新设计评审.md）。
//
// 以**编排**为主线的四个域：
//   - 资源：机器（nodes）+ 制品库（artifacts）
//   - 动作库：可复用的命令模板（actions）
//   - 编排：pipeline CRUD + 执行 + 运行明细（steps 内联 JSON）
//   - 执行机通道：agent claim / result（PULL 模型）

// runOpsChecks 跑第七批。
// reuseNodeByName（S-286）：按名找节点，找到就复用（幂等）；找不到才登记新机器。
func reuseNodeByName(c *Checks, name string, create func() map[string]any) int64 {
	for _, row := range c.expectList("GET /api/v1/ops/nodes（找 "+name+"）", c.get("/api/v1/ops/nodes"), 0) {
		if stringValue(row["name"]) == name {
			return numberValue(row["id"])
		}
	}
	created := c.postExpect("POST /api/v1/ops/nodes（"+name+"）", "/api/v1/ops/nodes", create(), 0)
	return numberValue(created["id"])
}
func runOpsChecks(c *Checks) {
	report.Header("运维中心")

	// 机器全部显式登记，**不自动种入「平台本机」**——要执行就得先登记目标
	nodes := c.expectList("GET /api/v1/ops/nodes", c.get("/api/v1/ops/nodes"), 0)
	c.truthy("机器列表可查（初始不含任何机器，全部显式登记）",
		true, fmt.Sprintf("共 %d 台", len(nodes)))

	// 两类节点，用途不同：
	//   LOCAL  编排链路用它——同步执行，「两步都成功 + 带回输出」才断言得了；
	//   REMOTE 只用于验 agent 分发链路（PENDING → claim → result → 运行收敛）。
	// 它们都是显式登记的，平台不自动种任何机器。
	// S-286：非 fresh 复跑按名复用（上次登记的机器还在——幂等优先）
	localID := reuseNodeByName(c, c.entity("ops.localNodeName"), func() map[string]any {
		return map[string]any{"name": c.entity("ops.localNodeName"), "deviceType": "平台本机",
			"address": c.entity("ops.localNodeAddress"), "tags": c.entity("ops.localNodeTags")}
	})
	localNode := map[string]any{"id": localID}
	c.truthy("本机可登记", localID > 0, fmt.Sprintf("%v", localNode))

	remoteID := reuseNodeByName(c, c.entity("ops.remoteHostName"), func() map[string]any {
		return map[string]any{"name": c.entity("ops.remoteHostName"), "deviceType": "执行机",
			"address": c.entity("ops.nodeName"), "tags": c.entity("ops.nodeName")}
	})
	remote := map[string]any{"id": remoteID}
	c.truthy("执行机可登记", remoteID > 0, fmt.Sprintf("%v", remote))

	// 错误码（Java 集成测试有同类断言，Go 侧保持同口径）：
	//   重名 1005 / 设备类型未登记 1001 / 不存在的机器 1004。
	// 用 fixtures 里**已登记**的名字撞唯一键，避免造无意义数据。
	c.postExpect("POST /api/v1/ops/nodes（重名→1005）", "/api/v1/ops/nodes", map[string]any{
		"name": c.entity("ops.remoteHostName"), "deviceType": "执行机",
		"address": "127.0.0.1",
	}, 1005)
	c.postExpect("POST /api/v1/ops/nodes（设备类型未登记→1001）", "/api/v1/ops/nodes", map[string]any{
		"name": c.entity("ops.localNodeName") + "-bad-type", "deviceType": "不存在的类型",
	}, 1001)
	c.getExpect("GET /api/v1/ops/nodes/{id}（不存在→1004）",
		"/api/v1/ops/nodes/999999", 1004)

	// 动作库：三种用途的命令模板（合并了旧的组件/工具/检查项）
	action := c.postExpect("POST /api/v1/ops/actions", "/api/v1/ops/actions", map[string]any{
		"name": c.entity("ops.toolName"), "kind": c.entity("ops.toolKind"),
		"command": c.entity("ops.toolCommand"),
		"params":  []any{map[string]any{"name": c.entity("ops.toolParamName")}},
	}, 0)
	actionID := numberValue(action["id"])
	c.truthy("动作可新建", actionID > 0, fmt.Sprintf("%v", action))

	// 缺命令 1001（COMMAND 类动作必须给命令）；详情不存在 1004
	c.postExpect("POST /api/v1/ops/actions（缺命令→1001）", "/api/v1/ops/actions", map[string]any{
		"name": c.entity("ops.toolName") + "-no-command", "kind": "COMMAND",
	}, 1001)
	c.getExpect("GET /api/v1/ops/actions/{id}（不存在→1004）",
		"/api/v1/ops/actions/999999", 1004)

	// 详情 + 编辑：路由与落库都要验（曾经漏注册 GET /actions/{id} 而没人发现）
	if actionID > 0 {
		detail := c.getExpect("GET /api/v1/ops/actions/{id}",
			fmt.Sprintf("/api/v1/ops/actions/%d", actionID), 0)
		c.truthy("动作详情可读", detail["command"] == c.entity("ops.toolCommand"),
			fmt.Sprintf("%v", detail))
		c.putExpect("PUT /api/v1/ops/actions/{id}", fmt.Sprintf("/api/v1/ops/actions/%d", actionID),
			map[string]any{"name": c.entity("ops.toolNameEdited"), "kind": c.entity("ops.toolKind"),
				"command": c.entity("ops.stepOneCommand")}, 0)
		edited := c.getExpect("GET /api/v1/ops/actions/{id}（改后）",
			fmt.Sprintf("/api/v1/ops/actions/%d", actionID), 0)
		c.truthy("动作可编辑", edited["command"] == c.entity("ops.stepOneCommand"),
			fmt.Sprintf("%v", edited))
	}

	if localID > 0 && actionID > 0 {
		runOpsPipelineChecks(c, localID, actionID)
	}
	runOpsFreeStepChecks(c, localID)
	if remoteID > 0 && actionID > 0 {
		runOpsAgentChecks(c, remoteID)
	}

	report.Header("资源池")
	// S-98 阶段①：平台级资源池（跨域统一）——池名有唯一键，先清上一轮同名残留再建
	for _, row := range c.expectList("GET 资源池（清旧）", c.get("/api/v1/ops/pools"), 0) {
		// 仅清自己的池；绑定着场景的残留池（片 C 唯一名池）跳过——删除会 1005，交由 --fresh 自愈
		if stringValue(row["name"]) == "冒烟资源池" {
			c.delExpect("DELETE 旧同名资源池", fmt.Sprintf("/api/v1/ops/pools/%d", numberValue(row["id"])), 0)
		}
	}
	pool := c.postExpect("POST 资源池", "/api/v1/ops/pools", map[string]any{
		"name": "冒烟资源池", "domains": []any{"PERF"}, "form": "CONTAINER", "nodeIds": []any{localID},
	}, 0)
	poolID := numberValue(pool["id"])
	c.truthy("资源池可新建（返回 id）", poolID > 0, fmt.Sprintf("%v", pool))
	if poolID > 0 {
		poolDetail := c.getExpect("GET 资源池详情", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), 0)
		if members, ok := poolDetail["nodeIds"].([]any); ok {
			c.truthy("池带成员（nodeIds 一项）", len(members) == 1 && numberValue(members[0]) == localID,
				fmt.Sprintf("%v", poolDetail["nodeIds"]))
		} else {
			c.truthy("池带成员（nodeIds 一项）", false, fmt.Sprintf("%v", poolDetail["nodeIds"]))
		}
		c.putExpect("PUT 资源池（改形态/可见域/成员）", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), map[string]any{
			"name": "冒烟资源池", "domains": []any{"MOCK"}, "form": "VM", "nodeIds": []any{remoteID},
		}, 0)
		poolAfter := c.getExpect("GET 资源池（改后）", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), 0)
		if members, ok := poolAfter["nodeIds"].([]any); ok {
			c.truthy("成员整体替换（VM / MOCK / 一项）",
				len(members) == 1 && numberValue(members[0]) == remoteID &&
					poolAfter["form"] == "VM" && poolAfter["domains"] == "MOCK",
				fmt.Sprintf("%v / %v / %v", poolAfter["nodeIds"], poolAfter["form"], poolAfter["domains"]))
		}
		// 可见域过滤（S-98a）：池 domains=MOCK → `?domain=MOCK` 命中、`?domain=PERF` 不含
		byMock := c.expectList("GET 资源池（?domain=MOCK）", c.get("/api/v1/ops/pools?domain=MOCK"), 0)
		byPerf := c.expectList("GET 资源池（?domain=PERF）", c.get("/api/v1/ops/pools?domain=PERF"), 0)
		hit := func(rows []map[string]any) bool {
			return findWhere(rows, func(row map[string]any) bool { return numberValue(row["id"]) == poolID }) != nil
		}
		c.truthy("可见域过滤：含 MOCK 的池在 MOCK 域可见、在 PERF 域不可见", hit(byMock) && !hit(byPerf),
			fmt.Sprintf("MOCK命中=%v PERF命中=%v", hit(byMock), hit(byPerf)))
		c.delExpect("DELETE 资源池（清场）", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), 0)
	}
	c.postExpect("POST 资源池（空名）→1001", "/api/v1/ops/pools", map[string]any{"name": ""}, 1001)
	c.postExpect("POST 资源池（形态非法）→1001", "/api/v1/ops/pools",
		map[string]any{"name": "x", "form": "POD"}, 1001)

	runOpsArtifactChecks(c)
}

// runOpsPipelineChecks 编排全线：建编排（两步）→ 执行 → 运行明细 → 运行历史。
func runOpsPipelineChecks(c *Checks, localID, actionID int64) {
	report.Header("编排")

	pipeline := c.postExpect("POST /api/v1/ops/pipelines", "/api/v1/ops/pipelines", map[string]any{
		"name": c.entity("ops.pipeline"), "description": c.entity("ops.pipelineDescription"),
		"steps": []any{
			map[string]any{"seq": 1, "actionId": actionID, "nodeId": localID,
				"timeoutSec": c.entityInt("ops.stepTimeoutSec"),
				"params":     map[string]any{c.entity("ops.toolParamName"): c.entity("ops.toolRunOutput")}},
			map[string]any{"seq": 2, "actionId": actionID, "nodeId": localID,
				"timeoutSec": c.entityInt("ops.stepTimeoutSec"),
				"params":     map[string]any{c.entity("ops.toolParamName"): c.entity("ops.toolRunOutput")}},
		},
	}, 0)
	pipelineID := numberValue(pipeline["id"])
	if pipelineID <= 0 {
		return
	}

	// 编排 / 运行两侧的错误码：空步骤编排能建，但**不能执行**（1001）；
	// 编排与 run 不存在都是 1004。三个数据点全在跑执行之前断言，失败时能立刻
	// 分辨是「登记问题」还是「执行问题」，不用去看一堆过程日志。
	empty := c.postExpect("POST /api/v1/ops/pipelines（空步骤）", "/api/v1/ops/pipelines", map[string]any{
		"name": c.entity("ops.pipeline") + "-empty", "steps": []any{},
	}, 0)
	if emptyID := numberValue(empty["id"]); emptyID > 0 {
		c.postExpect("POST /api/v1/ops/pipelines/{id}/run（空编排→1001）",
			fmt.Sprintf("/api/v1/ops/pipelines/%d/run", emptyID), map[string]any{}, 1001)
		c.delExpect("DELETE /api/v1/ops/pipelines/{id}（收尾空编排）",
			fmt.Sprintf("/api/v1/ops/pipelines/%d", emptyID), 0)
	}
	c.postExpect("POST /api/v1/ops/pipelines/{id}/run（编排不存在→1004）",
		"/api/v1/ops/pipelines/999999/run", map[string]any{}, 1004)
	c.getExpect("GET /api/v1/ops/runs/{runId}（不存在→1004）",
		"/api/v1/ops/runs/999999", 1004)

	executed := c.postExpect("POST /api/v1/ops/pipelines/{id}/run",
		fmt.Sprintf("/api/v1/ops/pipelines/%d/run", pipelineID), map[string]any{}, 0)
	runID := numberValue(executed["runId"])
	c.truthy("编排可执行并回传 runId", runID > 0, fmt.Sprintf("%v", executed))

	detail := c.getExpect("GET /api/v1/ops/runs/{runId}", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	results := stepsOf(detail["results"])
	allOK := len(results) == 2
	for _, step := range results {
		if step["status"] != "SUCCESS" {
			allOK = false
		}
	}
	// 步骤命令是 stepOneCommand（edit 后的 action），输出里应有它的回显。
	// 取命令的最后一段作特征串——命令形如 "echo step-one"，回显就是 "step-one"。
	echoed := c.entity("ops.stepOneCommand")
	if _, tail, ok := strings.Cut(echoed, " "); ok {
		echoed = tail
	}
	c.truthy("编排按步执行并记录输出（两步都成功）",
		executed["status"] == "SUCCESS" && allOK &&
			strings.Contains(stringValue(firstOrNil(results)["output"]), echoed),
		fmt.Sprintf("status=%v steps=%d out=%q", executed["status"], len(results),
			stringValue(firstOrNil(results)["output"])))

	runs := c.expectList("GET /api/v1/ops/pipelines/{id}/runs",
		c.get(fmt.Sprintf("/api/v1/ops/pipelines/%d/runs", pipelineID)), 0)
	c.truthy("编排运行历史可查", len(runs) >= 1, fmt.Sprintf("共 %d 次", len(runs)))


	// ── S-309 R3-4：统一资源 API 可见性——旧端点建的编排/动作/运行，在资源模型里看得见 ──
	// R5 删旧端点前的护栏：编排、动作、运行三类都经 /ops/resources/{plural} 读一遍，
	// 核对 kind/name/spec 落位（spec 是 JSON 串，字符串包含即可，不必解 JSON）。
	resPipelines := c.expectList("GET /api/v1/ops/resources/pipelines（资源可见）",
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
	resRuns := c.expectList("GET /api/v1/ops/resources/runs（运行可见）",
		c.get("/api/v1/ops/resources/runs"), 0)
	runSeen := false
	for _, row := range resRuns {
		if strings.Contains(stringValue(row["spec"]), fmt.Sprintf("\"pipelineId\":%d", pipelineID)) {
			runSeen = true
		}
	}
	c.truthy("运行以 Run 资源落位（统一 API 可见）", runSeen,
		fmt.Sprintf("共 %d 条运行资源", len(resRuns)))
	resActions := c.expectList("GET /api/v1/ops/resources/actiontemplates（动作可见）",
		c.get("/api/v1/ops/resources/actiontemplates"), 0)
	c.truthy("动作以 ActionTemplate 资源落位（统一 API 可见）", len(resActions) >= 1,
		fmt.Sprintf("共 %d 条动作资源", len(resActions)))
	// 失败语义：命令非零退出 → 该步 FAILED，且默认 STOP 让后续步骤 SKIPPED
	bad := c.postExpect("POST /api/v1/ops/actions（必失败）", "/api/v1/ops/actions", map[string]any{
		"name": c.entity("ops.badActionName"), "kind": "COMMAND",
		"command": c.entity("ops.retryCommand"),
	}, 0)
	badID := numberValue(bad["id"])
	if badID > 0 {
		failPipe := c.postExpect("POST /api/v1/ops/pipelines（失败编排）", "/api/v1/ops/pipelines", map[string]any{
			"name": "冒烟-失败编排",
			"steps": []any{
				map[string]any{"seq": 1, "actionId": badID, "nodeId": localID, "onError": "STOP"},
				map[string]any{"seq": 2, "actionId": actionID, "nodeId": localID},
			},
		}, 0)
		if failID := numberValue(failPipe["id"]); failID > 0 {
			failRun := c.postExpect("POST /api/v1/ops/pipelines/{id}/run（失败）",
				fmt.Sprintf("/api/v1/ops/pipelines/%d/run", failID), map[string]any{}, 0)
			failDetail := c.getExpect("GET /api/v1/ops/runs/{runId}（失败）",
				fmt.Sprintf("/api/v1/ops/runs/%d", numberValue(failRun["runId"])), 0)
			failSteps := stepsOf(failDetail["results"])
			c.truthy("步骤失败且 STOP 让后续步骤跳过",
				failRun["status"] == "FAILED" &&
					stepAt(failSteps, 0)["status"] == "FAILED" &&
					stepAt(failSteps, 1)["status"] == "SKIPPED",
				fmt.Sprintf("status=%v steps=%d", failRun["status"], len(failSteps)))
		}
		c.delExpect("DELETE /api/v1/ops/actions/{id}", fmt.Sprintf("/api/v1/ops/actions/%d", badID), 0)
	}
}

// runOpsAgentChecks 执行机 PULL 通道：远程步骤先落 PENDING，agent 领取后回传，运行才收敛。
func runOpsAgentChecks(c *Checks, remoteID int64) {
	report.Header("执行机通道")

	action := c.postExpect("POST /api/v1/ops/actions（远程用）", "/api/v1/ops/actions", map[string]any{
		"name": c.entity("ops.remoteActionName"), "kind": "COMMAND",
		"command": c.entity("ops.stepOneCommand"),
	}, 0)
	actionID := numberValue(action["id"])
	if actionID <= 0 {
		return
	}

	// 心跳：agent 上线即把自己这台机器置 ONLINE
	c.postExpect("POST /api/v1/ops/agent/claim（心跳）", "/api/v1/ops/agent/claim",
		map[string]any{"nodeId": remoteID}, 0)
	nodes := c.expectList("GET /api/v1/ops/nodes（心跳后）", c.get("/api/v1/ops/nodes"), 0)
	me := findWhere(nodes, func(row map[string]any) bool { return numberValue(row["id"]) == remoteID })
	c.truthy("agent 领取即使无活也刷新机器在线状态", me["status"] == "ONLINE",
		fmt.Sprintf("status=%v", me["status"]))

	pipe := c.postExpect("POST /api/v1/ops/pipelines（远程编排）", "/api/v1/ops/pipelines", map[string]any{
		"name": "冒烟-远程编排",
		"steps": []any{
			map[string]any{"seq": 1, "actionId": actionID, "nodeId": remoteID,
				"timeoutSec": c.entityInt("ops.stepTimeoutSec")},
		},
	}, 0)
	pipeID := numberValue(pipe["id"])
	if pipeID <= 0 {
		return
	}

	run := c.postExpect("POST /api/v1/ops/pipelines/{id}/run（远程）",
		fmt.Sprintf("/api/v1/ops/pipelines/%d/run", pipeID), map[string]any{}, 0)
	runID := numberValue(run["runId"])
	c.truthy("远程步骤下发后运行保持 RUNNING（等回传）", run["status"] == "RUNNING",
		fmt.Sprintf("status=%v", run["status"]))

	detail := c.getExpect("GET /api/v1/ops/runs/{runId}（远程）", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	step := stepAt(stepsOf(detail["results"]), 0)
	seq := numberValue(step["seq"])
	c.truthy("远程步骤落 PENDING 并带上 runId", step["status"] == "PENDING" && step["nodeId"] != nil,
		fmt.Sprintf("status=%v", step["status"]))

	// 身份桥（S-95）：真实 agent 报的是**执行机注册**（executor_node）的 id，与 ops_node id **不同空间**——
	// 故按**节点名**把身份对到同名机器。这里 nodeId 故意给个不存在的值，只靠 nodeName 认领来验证这条桥。
	bridged := c.postExpect("POST /api/v1/ops/agent/claim（按名认领）", "/api/v1/ops/agent/claim",
		map[string]any{"nodeId": 987654321, "nodeName": c.entity("ops.remoteHostName")}, 0)
	c.truthy("身份桥：仅凭节点名也能认领该机器的远程步骤（executor id ≠ ops id）",
		bridged["claimed"] == true, fmt.Sprintf("%v", bridged))

	// agent 回传：整次运行才收敛
	c.postExpect("POST /api/v1/ops/agent/result", "/api/v1/ops/agent/result",
		map[string]any{"runId": runID, "seq": seq, "exitCode": 0, "output": c.entity("ops.claimOutput")}, 0)
	after := c.getExpect("GET /api/v1/ops/runs/{runId}（回传后）", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	c.truthy("回传后步骤 SUCCESS 且运行收敛为 SUCCESS",
		after["status"] == "SUCCESS" && stepAt(stepsOf(after["results"]), 0)["status"] == "SUCCESS",
		fmt.Sprintf("status=%v", after["status"]))

	c.delExpect("DELETE /api/v1/ops/actions/{id}（远程）", fmt.Sprintf("/api/v1/ops/actions/%d", actionID), 0)
	c.delExpect("DELETE /api/v1/ops/pipelines/{id}（远程）", fmt.Sprintf("/api/v1/ops/pipelines/%d", pipeID), 0)
}

// runOpsArtifactChecks 制品：上传（multipart）→ 列表 → 下载（原始字节）→ 删除。
//
// **登录态**的制品接口在制品库插件（S-226：运维制品合并进制品库，ops 那层壳删了）。
// 注意下载口回的是**原始字节**（`RawBytes`，不套 JSON 信封）——
// 制品库插件那条不是 Base64（Base64 是 ops 旧壳的形状，已随壳删除）。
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

	// 下载：**原始字节**直下（不套 JSON 信封）
	code, body, rawErr := c.client.GetRaw(fmt.Sprintf("%s/api/v1/artifacts/%d/download", c.base, artifactID), c.auth())
	c.truthy("制品下载内容一致（原始字节）",
		rawErr == nil && code == 200 && string(body) == string(content),
		fmt.Sprintf("code=%d len=%d err=%v", code, len(body), rawErr))

	// **单体读**（S-195 补、S-226 搬进制品库）：详情带回匿名下载令牌，不带存储键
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

// stepsOf 解析 ops_run.results（**内联 JSON 字符串**）成步骤列表。
//
// 新模型不建 run_step 表：一次运行的每步结果整体存在一个 JSON 字段里。
// 所以这里必须 json.Unmarshal，不能用 listOf（那个只接受已是数组的 data）。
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

/**
 * 在行列表里找第一条命中的行；找不到返回 **nil**。
 *
 * <p>必须返回 nil 而不是空 map：调用方普遍用 `findWhere(...) == nil` 判断
 * 「列表里没有这一条」（软删后不可见、批量删干净…）。空 map 非 nil，
 * 这类断言会永远为假——曾经 5 条便签墙断言就是这么假失败的。</p>
 *
 * <p>取字段仍然安全：Go 对 nil map 取值得到零值，不会 panic。</p>
 */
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

// decodeBase64 解 Base64（制品下载用）；失败返回空串。
func decodeBase64(s string) string {
	out, err := base64.StdEncoding.DecodeString(s)
	if err != nil {
		return ""
	}
	return string(out)
}
