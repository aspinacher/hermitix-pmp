package tasks

import (
	"fmt"

	"hermitix-orbit/tool/pkg/report"
)

// 第五批业务断言：项目文档树、计划外部事件触发、定时任务调度器。
// 对齐 tools/scripts/tools/smoke_docs.py / smoke_planhook.py。
//
// 结果输出（smoke_sink.py）依赖性能场景（/scenarios/{sid}/advanced），
// 待 perf_smoke 批次迁完后再一并接，本批不含。

// runWorkspaceChecks 跑第五批（需已有计划，见 api_smoke 前几批的建单）。
func runWorkspaceChecks(c *Checks, planID int64) {
	runDocChecks(c)
	runPhaseChecks(c)
	runPlanHookChecks(c, planID)
}

// ---------- 项目阶段 + 过程清单（T-8 PMP 融合）----------

// runPhaseChecks 覆盖阶段种子 / 增删改 / 同名拒绝 / 删后名字可复用 / 过程清单自动判定。
//
// <p><b>为什么这条要跑在容器（MySQL）上</b>：软删释放唯一键的 SQL 曾写成
// {@code name || '#deleted-' || id}——SQLite 下 {@code ||} 是拼接、一切正常，
// 但 MySQL 默认把 {@code ||} 当**逻辑或**，会强制 name 转 DOUBLE 而报
// "Truncated incorrect DOUBLE value"，DELETE 直接 500。SQLite 单测照不出来，
// 只有对容器这一遍能拦住——故此处对 DELETE 专门断言。</p>
func runPhaseChecks(c *Checks) {
	report.Header("项目阶段")
	f := c.workspaceF()

	seeded := c.expectList("GET "+f+"/phases", c.get(f+"/phases"), 0)
	names := map[string]bool{}
	for _, row := range seeded {
		names[stringValue(row["name"])] = true
	}
	c.truthy("首次读取种入默认阶段（启动…收尾）",
		names["启动"] && names["收尾"], fmt.Sprintf("共 %d 条", len(seeded)))

	phaseName := "冒烟-阶段-新增"
	created := c.postExpect("POST "+f+"/phases", f+"/phases", map[string]any{"name": phaseName}, 0)
	phaseID := numberValue(created["id"])
	c.truthy("可新建阶段", phaseID > 0, fmt.Sprintf("%v", created))

	// 同名被拒（1005 冲突）
	dupResp, err := c.client.PostJSON(c.base+f+"/phases", map[string]any{"name": phaseName}, c.auth())
	dupCode := -1
	if err == nil {
		dupCode = httpCode(dupResp)
	}
	c.truthy("同名阶段被拒（1005）", dupCode == 1005, fmt.Sprintf("code=%d", dupCode))

	// 改名 + 状态 + 计划起止
	renamed := phaseName + "-改"
	c.putExpect("PUT "+f+"/phases/{id}", fmt.Sprintf("%s/phases/%d", f, phaseID), map[string]any{
		"name": renamed, "orderIndex": 99, "status": "ACTIVE",
		"plannedStart": "2026-01-01", "plannedEnd": "2026-02-01",
	}, 0)
	rows := indexByID(c.expectList("GET "+f+"/phases（改后）", c.get(f+"/phases"), 0))
	row := rows[phaseID]
	c.truthy("阶段可改名 / 改状态",
		stringValue(row["name"]) == renamed && stringValue(row["status"]) == "ACTIVE",
		fmt.Sprintf("%v", row))

	// 删除（软删并释放唯一键）——MySQL 可移植性的哨兵，见本函数头注释
	c.delExpect("DELETE "+f+"/phases/{id}", fmt.Sprintf("%s/phases/%d", f, phaseID), 0)
	after := indexByID(c.expectList("GET "+f+"/phases（删后）", c.get(f+"/phases"), 0))
	c.truthy("删除阶段后列表不含它", after[phaseID] == nil, fmt.Sprintf("still=%v", after[phaseID]))
	// 删掉的名字**可重建**（唯一键已被释放）——建完随手清掉，别留残留
	recreated := c.postExpect("POST "+f+"/phases（重建同名）", f+"/phases", map[string]any{"name": renamed}, 0)
	if id := numberValue(recreated["id"]); id > 0 {
		c.delExpect("DELETE "+f+"/phases/{id}（清理）", fmt.Sprintf("%s/phases/%d", f, id), 0)
	}

	// 推进 / 回退：新阶段追加到末尾（max+1），故 A 的后继必是紧随其后的 B——
	// order_index 是连续整数，两者之间不可能再夹一段。
	advA := c.postExpect("POST "+f+"/phases（推进用A）", f+"/phases", map[string]any{"name": "冒烟-阶段-推进A"}, 0)
	advB := c.postExpect("POST "+f+"/phases（推进用B）", f+"/phases", map[string]any{"name": "冒烟-阶段-推进B"}, 0)
	idA := numberValue(advA["id"])
	idB := numberValue(advB["id"])

	adv := c.postExpect("POST "+f+"/phases/{id}/advance", fmt.Sprintf("%s/phases/%d/advance", f, idA), map[string]any{}, 0)
	c.truthy("推进：当前置 DONE 并点名后继",
		stringValue(adv["status"]) == "DONE" && numberValue(adv["nextId"]) == idB, fmt.Sprintf("%v", adv))
	afterAdv := indexByID(c.expectList("GET "+f+"/phases（推进后）", c.get(f+"/phases"), 0))
	c.truthy("推进：当前 DONE 且补了实际完成时间",
		stringValue(afterAdv[idA]["status"]) == "DONE" && stringValue(afterAdv[idA]["actualEnd"]) != "",
		fmt.Sprintf("%v", afterAdv[idA]))
	c.truthy("推进：后继置 ACTIVE 且补了实际开始",
		stringValue(afterAdv[idB]["status"]) == "ACTIVE" && stringValue(afterAdv[idB]["actualStart"]) != "",
		fmt.Sprintf("%v", afterAdv[idB]))

	back := c.postExpect("POST "+f+"/phases/{id}/rollback", fmt.Sprintf("%s/phases/%d/rollback", f, idA), map[string]any{}, 0)
	c.truthy("回退：当前回 ACTIVE", stringValue(back["status"]) == "ACTIVE", fmt.Sprintf("%v", back))
	afterBack := indexByID(c.expectList("GET "+f+"/phases（回退后）", c.get(f+"/phases"), 0))
	c.truthy("回退：当前清实际完成时间、后继退回 PENDING",
		stringValue(afterBack[idA]["actualEnd"]) == "" && stringValue(afterBack[idB]["status"]) == "PENDING",
		fmt.Sprintf("A=%v B=%v", afterBack[idA], afterBack[idB]))

	c.delExpect("DELETE "+f+"/phases/{id}（推进A清理）", fmt.Sprintf("%s/phases/%d", f, idA), 0)
	c.delExpect("DELETE "+f+"/phases/{id}（推进B清理）", fmt.Sprintf("%s/phases/%d", f, idB), 0)

	runPhaseChecklistChecks(c)
}

// runPhaseChecklistChecks 覆盖过程清单：默认种子 / 含自动判定项 / 手工项可勾 / 自动项不可手点。
func runPhaseChecklistChecks(c *Checks) {
	report.Header("过程清单")
	f := c.workspaceF()

	items := c.expectList("GET "+f+"/phase-checklist", c.get(f+"/phase-checklist"), 0)
	c.truthy("过程清单种入默认项", len(items) > 0, fmt.Sprintf("共 %d 条", len(items)))

	var manualID, autoID int64
	for _, row := range items {
		if stringValue(row["statsKey"]) != "" {
			if autoID == 0 {
				autoID = numberValue(row["id"])
			}
		} else if manualID == 0 {
			manualID = numberValue(row["id"])
		}
	}
	c.truthy("清单含自动判定项（声明了 statsKey）", autoID > 0, "")

	if manualID > 0 {
		c.putExpect("PUT "+f+"/phase-checklist/{id}", fmt.Sprintf("%s/phase-checklist/%d", f, manualID),
			map[string]any{"done": true}, 0)
		rows := indexByID(c.expectList("GET "+f+"/phase-checklist（勾后）", c.get(f+"/phase-checklist"), 0))
		c.truthy("手工项可勾选（done=true）", rows[manualID]["done"] == true, fmt.Sprintf("%v", rows[manualID]))
		// 复原，别把冒烟项目的清单改花了
		c.putExpect("PUT "+f+"/phase-checklist/{id}（复原）", fmt.Sprintf("%s/phase-checklist/%d", f, manualID),
			map[string]any{"done": false}, 0)
	}

	if autoID > 0 {
		autoResp, err := c.client.PutJSON(c.base+fmt.Sprintf("%s/phase-checklist/%d", f, autoID),
			map[string]any{"done": true}, c.auth())
		autoCode := -1
		if err == nil {
			autoCode = httpCode(autoResp)
		}
		c.truthy("自动判定项不可手点（1001）", autoCode == 1001, fmt.Sprintf("code=%d", autoCode))
	}
}

// ---------- 项目文档 ----------

func runDocChecks(c *Checks) {
	report.Header("项目文档")
	f := c.workspaceF()

	parent := c.postExpect("POST "+f+"/docs（父）", f+"/docs", map[string]any{
		"title": c.entity("docs.parentTitle"), "kind": c.entity("docs.markdownKind"),
		"content": c.entity("docs.parentContent"),
	}, 0)
	child := c.postExpect("POST "+f+"/docs（子）", f+"/docs", map[string]any{
		"title": c.entity("docs.childTitle"), "kind": c.entity("docs.markdownKind"),
		"content":  c.entity("docs.childContent"),
		"parentId": parent["id"],
	}, 0)
	tree := c.expectList("GET "+f+"/docs/tree", c.get(f+"/docs/tree"), 0)
	byID := indexByID(tree)
	c.truthy("文档树可多级嵌套（子文档挂在父文档下）",
		numberValue(byID[numberValue(child["id"])]["parentId"]) == numberValue(parent["id"]) &&
			byID[numberValue(parent["id"])]["parentId"] == nil,
		fmt.Sprintf("child=%v parent=%v", byID[numberValue(child["id"])], byID[numberValue(parent["id"])]))

	doc := c.postExpect("POST "+f+"/docs（表格）", f+"/docs", map[string]any{
		"title": c.entity("docs.tableTitle"), "kind": c.entity("docs.tableKind"),
		"content": c.entity("docs.tableContent"),
	}, 0)
	docID := numberValue(doc["id"])
	detail := c.getExpect("GET "+f+"/docs/{id}", fmt.Sprintf("%s/docs/%d", f, docID), 0)
	c.truthy("文档类型可存取（kind=TABLE）", detail["kind"] == c.entity("docs.tableKind"), fmt.Sprintf("%v", detail))

	// 整体 PUT 也能改父子关系
	c.putExpect("PUT "+f+"/docs/{id}", fmt.Sprintf("%s/docs/%d", f, docID), map[string]any{
		"title": c.entity("docs.tableTitle"), "kind": c.entity("docs.tableKind"),
		"content": c.entity("docs.tableContentEdited"), "parentId": parent["id"],
	}, 0)
	moved := indexByID(c.expectList("GET "+f+"/docs/tree（移动后）", c.get(f+"/docs/tree"), 0))
	c.truthy("文档可在树上移动（parentId 生效）",
		numberValue(moved[docID]["parentId"]) == numberValue(parent["id"]), fmt.Sprintf("%v", moved[docID]))

	// 专用移动接口：只动父子关系、不动正文；不能挂到自己子文档下（成环）
	c.putExpect("PUT "+f+"/docs/{id}/move（移到顶层）", fmt.Sprintf("%s/docs/%d/move", f, docID),
		map[string]any{"parentId": nil}, 0)
	toRoot := indexByID(c.expectList("GET "+f+"/docs/tree（顶层）", c.get(f+"/docs/tree"), 0))
	c.truthy("专用移动接口：移到顶层（仅动父子关系）",
		toRoot[docID]["parentId"] == nil, fmt.Sprintf("%v", toRoot[docID]))

	c.putExpect("PUT "+f+"/docs/{id}/move（移入父）", fmt.Sprintf("%s/docs/%d/move", f, docID),
		map[string]any{"parentId": parent["id"]}, 0)
	nested := indexByID(c.expectList("GET "+f+"/docs/tree（移入父）", c.get(f+"/docs/tree"), 0))
	c.truthy("专用移动接口：移入父文档",
		numberValue(nested[docID]["parentId"]) == numberValue(parent["id"]), fmt.Sprintf("%v", nested[docID]))

	// 移动成环被拒（把父挂到自己的子下）
	cycleResp, err := c.client.PutJSON(c.base+fmt.Sprintf("%s/docs/%d/move", f, numberValue(parent["id"])),
		map[string]any{"parentId": docID}, c.auth())
	cycleCode := -1
	if err == nil {
		cycleCode = httpCode(cycleResp)
	}
	c.truthy("移动成环被拒（1001）", cycleCode == 1001, fmt.Sprintf("code=%d", cycleCode))

	contentAfterMove := stringValue(c.getExpect("GET "+f+"/docs/{id}（正文未变）", fmt.Sprintf("%s/docs/%d", f, docID), 0)["content"])
	c.truthy("专用移动接口不改正文", contentAfterMove == c.entity("docs.tableContentEdited"), fmt.Sprintf("content=%s", contentAfterMove))

	// 删父文档 → 子文档上提一级
	c.delExpect("DELETE "+f+"/docs/{id}（父）", fmt.Sprintf("%s/docs/%d", f, numberValue(parent["id"])), 0)
	after := indexByID(c.expectList("GET "+f+"/docs/tree（删父后）", c.get(f+"/docs/tree"), 0))
	c.truthy("删父文档后子文档上提一级（不丢）",
		numberValue(child["id"]) > 0 && after[numberValue(child["id"])]["parentId"] == nil,
		fmt.Sprintf("child=%v", after[numberValue(child["id"])]))

	// 分享链接匿名可读；取消后取不到
	share := c.postExpect("POST "+f+"/docs/{id}/share", fmt.Sprintf("%s/docs/%d/share", f, docID), map[string]any{}, 0)
	shareToken := stringValue(share["token"])
	if shareToken == "" {
		return
	}
	public, err := c.client.Get(c.base+"/api/v1/public/docs/"+shareToken, nil)
	publicCode := -1
	if err == nil {
		publicCode = httpCode(public)
	}
	publicTitle := stringValue(viewOf(public).Data["title"])
	c.truthy("分享链接匿名可读", publicCode == 0 && publicTitle == c.entity("docs.tableTitle"),
		fmt.Sprintf("code=%d title=%s", publicCode, publicTitle))

	c.delExpect("DELETE "+f+"/docs/{id}/share", fmt.Sprintf("%s/docs/%d/share", f, docID), 0)
	revoked, err := c.client.Get(c.base+"/api/v1/public/docs/"+shareToken, nil)
	revokedCode := -1
	if err == nil {
		revokedCode = httpCode(revoked)
	}
	c.truthy("取消分享后匿名接口取不到", revokedCode != 0, fmt.Sprintf("code=%d", revokedCode))

	runPrivateDocChecks(c)
	runProjectDocAggregateChecks(c)
}

func runPrivateDocChecks(c *Checks) {
	report.Header("个人文档")

	mine := c.postExpect("POST /api/v1/me/docs", "/api/v1/me/docs", map[string]any{
		"title": c.entity("docs.privateTitle"), "kind": c.entity("docs.markdownKind"),
		"content": c.entity("docs.privateContent"),
	}, 0)
	mineID := numberValue(mine["id"])
	if mineID <= 0 {
		return
	}
	myTree := c.expectList("GET /api/v1/me/docs/tree", c.get("/api/v1/me/docs/tree"), 0)
	inMine := false
	for _, row := range myTree {
		if row["title"] == c.entity("docs.privateTitle") {
			inMine = true
		}
	}
	c.truthy("个人文档可建可列（个人树）", inMine, fmt.Sprintf("共 %d 条", len(myTree)))

	// 个人文档**不进**工作类型的文档树
	inWorkspace := false
	for _, row := range c.expectList("GET "+c.workspaceF()+"/docs/tree", c.get(c.workspaceF()+"/docs/tree"), 0) {
		if row["title"] == "冒烟-个人文档" {
			inWorkspace = true
		}
	}
	c.truthy("个人文档不进工作类型文档树", !inWorkspace, "")

	c.putExpect("PUT /api/v1/me/docs/{id}", fmt.Sprintf("/api/v1/me/docs/%d", mineID), map[string]any{
		"title":   c.entity("docs.privateTitleEdited"),
		"content": c.entity("docs.privateContentEdited"),
	}, 0)
	edited := c.getExpect("GET /api/v1/me/docs/{id}", fmt.Sprintf("/api/v1/me/docs/%d", mineID), 0)
	c.truthy("个人文档可改可读", edited["title"] == c.entity("docs.privateTitleEdited"), fmt.Sprintf("%v", edited))

	c.delExpect("DELETE /api/v1/me/docs/{id}", fmt.Sprintf("/api/v1/me/docs/%d", mineID), 0)
	stillThere := false
	for _, row := range c.expectList("GET /api/v1/me/docs/tree（删后）", c.get("/api/v1/me/docs/tree"), 0) {
		if row["title"] == c.entity("docs.privateTitleEdited") {
			stillThere = true
		}
	}
	c.truthy("个人文档可删", !stillThere, "")
}

func runProjectDocAggregateChecks(c *Checks) {
	report.Header("项目文档聚合")

	// 「当前项目」是只读聚合：没有 POST 路由（1004）
	projectResp, err := c.client.PostJSON(c.base+c.workspaceF()+"/project-docs",
		map[string]any{"title": c.entity("docs.aggregateTitle")}, c.auth())
	code := -1
	if err == nil {
		code = httpCode(projectResp)
	}
	c.truthy("「当前项目」文档不可新建（只读聚合，1004）", code == 1004, fmt.Sprintf("code=%d", code))

	tree := c.expectList("GET "+c.workspaceF()+"/project-docs/tree",
		c.get(c.workspaceF()+"/project-docs/tree"), 0)
	found := false
	for _, row := range tree {
		if row["title"] == "冒烟表格" {
			found = true
		}
	}
	c.truthy("「当前项目」聚合列出各工作类型的文档", found, fmt.Sprintf("共 %d 条", len(tree)))
}

// ---------- 计划外部触发 + 调度器 ----------

func runPlanHookChecks(c *Checks, planID int64) {
	report.Header("计划外部触发")
	managePath := fmt.Sprintf("%s/plans/%d/hook", c.workspaceF(), planID)

	// 开启（分支过滤留空 = 任意分支）
	enabled := c.putExpect("PUT "+managePath, managePath, map[string]any{
		"enabled": true, "branchFilter": "",
	}, 0)
	hookToken := stringValue(enabled["token"])
	c.truthy("开启外部触发返回 hook token", hookToken != "", fmt.Sprintf("%v", enabled))
	if hookToken == "" {
		return
	}

	// 匿名 POST 触发（hook 路由是绝对路径，不在项目前缀下）
	triggered, err := c.client.PostJSON(c.base+"/api/v1/hooks/plans/"+hookToken,
		map[string]any{"ref": "refs/heads/main"}, nil)
	triggeredView := EnvelopeView{Code: -1}
	if err == nil {
		triggeredView = viewOf(triggered)
	}
	c.truthy("匿名 POST hook 触发计划执行（登记 HOOK 执行）",
		triggeredView.Data["triggered"] == true && triggeredView.Data["executionId"] != nil,
		fmt.Sprintf("%v", triggeredView.Data))

	// 分支过滤：只放行含 release 的 ref
	c.putExpect("PUT "+managePath+"（分支过滤）", managePath, map[string]any{
		"enabled": true, "branchFilter": "release",
	}, 0)
	skipped, err := c.client.PostJSON(c.base+"/api/v1/hooks/plans/"+hookToken,
		map[string]any{"ref": "refs/heads/main"}, nil)
	skippedView := EnvelopeView{Code: -1}
	if err == nil {
		skippedView = viewOf(skipped)
	}
	c.truthy("分支不匹配 → 不触发（triggered=false）",
		skippedView.Data["triggered"] == false, fmt.Sprintf("%v", skippedView.Data))

	// 停用后旧 token 立即失效
	c.putExpect("PUT "+managePath+"（停用）", managePath, map[string]any{
		"enabled": false, "branchFilter": "",
	}, 0)
	denied, err := c.client.PostJSON(c.base+"/api/v1/hooks/plans/"+hookToken,
		map[string]any{"ref": "refs/heads/main"}, nil)
	deniedCode := -1
	if err == nil {
		deniedCode = httpCode(denied)
	}
	c.truthy("停用后旧 token 不可用（1004）", deniedCode == 1004, fmt.Sprintf("code=%d", deniedCode))

	runSchedulerChecks(c)
}

func runSchedulerChecks(c *Checks) {
	report.Header("定时任务调度器")

	declared := c.expectList("GET /api/v1/system/scheduler", c.get("/api/v1/system/scheduler"), 0)
	keys := make([]string, 0, len(declared))
	for _, t := range declared {
		keys = append(keys, stringValue(t["key"]))
	}
	hasPlanDue := false
	for _, k := range keys {
		if k == "plan.due" {
			hasPlanDue = true
		}
	}
	c.truthy("定时任务调度器：可见插件声明的任务（含 plan.due）", hasPlanDue,
		fmt.Sprintf("共 %d 个任务", len(declared)))

	ran := c.postExpect("POST /api/v1/system/scheduler/run", "/api/v1/system/scheduler/run", map[string]any{}, 0)
	c.truthy("定时任务调度器：立即跑一遍（至少跑到 plan.due）",
		numberValue(ran["ran"]) >= 1, fmt.Sprintf("%v", ran))
}

// indexByID 把行列表转成 id → row 的映射，便于按 id 取父子关系。
func indexByID(rows []map[string]any) map[int64]map[string]any {
	out := make(map[int64]map[string]any, len(rows))
	for _, row := range rows {
		out[numberValue(row["id"])] = row
	}
	return out
}
