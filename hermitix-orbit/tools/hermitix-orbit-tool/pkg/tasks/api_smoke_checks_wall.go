package tasks

import (
	"fmt"
	"math"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 第八批业务断言：便签墙域——个人便签、项目便签墙、会议、日历日程、卡片协作、
// 看板分享与导入导出、项目 Webhook、知识库、问题分析、工作汇报季报年报。
// 对齐 tools/scripts/tools/smoke_wall.py（407 行）。

// runWallChecks 跑第八批。
func runWallChecks(c *Checks) {
	runPersonalNoteChecks(c)
	runProjectNoteChecks(c)
	runMeetingChecks(c)
	runScheduleChecks(c)
	runCardCollabChecks(c)
	runBoardShareChecks(c)
	runBoardIoChecks(c)
	runWebhookChecks(c)
	runKnowledgeChecks(c)
	runDiagChecks(c)
	runWorklogKindChecks(c)
}

// ---------- 个人便签（note 插件，平台级） ----------

func runPersonalNoteChecks(c *Checks) {
	report.Header("个人便签")

	note := c.postExpect("POST /api/v1/me/notes", "/api/v1/me/notes", map[string]any{
		"content": c.entity("note.content"), "color": c.entity("note.color"),
	}, 0)
	noteID := numberValue(note["id"])
	c.getExpect("GET /api/v1/me/notes", "/api/v1/me/notes", 0)
	c.putExpect("PUT /api/v1/me/notes/{id}", fmt.Sprintf("/api/v1/me/notes/%d", noteID), map[string]any{
		"content": c.entity("note.contentEdited"), "color": c.entity("note.colorEdited"),
	}, 0)
	c.putExpect("PUT /api/v1/me/notes/{id}/box", fmt.Sprintf("/api/v1/me/notes/%d/box", noteID),
		map[string]any{"x": 40, "y": 60, "w": 260, "h": 160}, 0)
	c.delExpect("DELETE /api/v1/me/notes/{id}", fmt.Sprintf("/api/v1/me/notes/%d", noteID), 0)

	notes := c.expectList("GET /api/v1/me/notes（删后）", c.get("/api/v1/me/notes"), 0)
	c.truthy("个人便签软删后列表不可见", findWhere(notes, func(r map[string]any) bool {
		return numberValue(r["id"]) == noteID
	}) == nil, fmt.Sprintf("共 %d 条", len(notes)))

	c.postExpect("POST /api/v1/me/notes/{id}/restore", fmt.Sprintf("/api/v1/me/notes/%d/restore", noteID),
		map[string]any{}, 0)
	notes = c.expectList("GET /api/v1/me/notes（恢复后）", c.get("/api/v1/me/notes"), 0)
	restored := findWhere(notes, func(r map[string]any) bool { return numberValue(r["id"]) == noteID })
	c.truthy("个人便签撤销恢复（正文还在）",
		restored != nil && restored["content"] == c.entity("note.contentEdited"), fmt.Sprintf("%v", restored))
	c.delExpect("DELETE /api/v1/me/notes/{id}（收尾）", fmt.Sprintf("/api/v1/me/notes/%d", noteID), 0)
	c.delExpect("DELETE /api/v1/me/notes（彻底清空）", "/api/v1/me/notes", 0)

	runPersonalCanvasChecks(c)
	runPersonalNoteTagChecks(c)
	runPersonalNoteBatchChecks(c)
}

func runPersonalCanvasChecks(c *Checks) {
	personal := c.postAcceptAny("POST /api/v1/me/note-canvases", "/api/v1/me/note-canvases", map[string]any{
		"name": c.entity("note.personalCanvas"),
	}, 0, 1007) // 1007 = 唯一键冲突（重复跑时该墙已存在）
	canvasID := numberValue(personal["id"])
	if canvasID <= 0 {
		// 已存在 → 从列表按名查回 id
		for _, row := range c.expectList("GET /api/v1/me/note-canvases", c.get("/api/v1/me/note-canvases"), 0) {
			if row["name"] == c.entity("note.personalCanvas") {
				canvasID = numberValue(row["id"])
				break
			}
		}
	}
	if canvasID <= 0 {
		return
	}
	c.postExpect("POST /api/v1/me/notes（个人画布）", "/api/v1/me/notes", map[string]any{
		"content": c.entity("note.personalCanvasNote"), "color": c.entity("note.personalCanvasColor"), "canvasId": canvasID,
	}, 0)
	onCanvas := c.expectList("GET /api/v1/me/notes?canvas=", c.get(fmt.Sprintf("/api/v1/me/notes?canvas=%d", canvasID)), 0)
	defaultView := c.expectList("GET /api/v1/me/notes（默认画布）", c.get("/api/v1/me/notes"), 0)
	c.truthy("个人便签墙：便签归属指定画布（默认画布看不到）",
		findWhere(onCanvas, func(r map[string]any) bool { return r["content"] == c.entity("note.personalCanvasNote") }) != nil &&
			findWhere(defaultView, func(r map[string]any) bool { return r["content"] == c.entity("note.personalCanvasNote") }) == nil,
		fmt.Sprintf("画布内 %d 条", len(onCanvas)))

	cn := firstOrNil(onCanvas)
	if cn == nil {
		return
	}
	cnID := numberValue(cn["id"])
	c.delExpect("DELETE /api/v1/me/notes/{id}", fmt.Sprintf("/api/v1/me/notes/%d", cnID), 0)
	c.postExpect("POST /api/v1/me/notes/{id}/restore", fmt.Sprintf("/api/v1/me/notes/%d/restore", cnID), map[string]any{}, 0)
	back := c.expectList("GET /api/v1/me/notes?canvas=（恢复后）", c.get(fmt.Sprintf("/api/v1/me/notes?canvas=%d", canvasID)), 0)
	c.truthy("个人画布便签可撤销恢复", findWhere(back, func(r map[string]any) bool {
		return numberValue(r["id"]) == cnID
	}) != nil, "")

	c.delExpect("DELETE /api/v1/me/note-canvases/{id}", fmt.Sprintf("/api/v1/me/note-canvases/%d", canvasID), 0)
	after := c.expectList("GET /api/v1/me/notes（删墙后）", c.get("/api/v1/me/notes"), 0)
	c.truthy("个人便签墙删除后便签一并删除",
		findWhere(after, func(r map[string]any) bool { return r["content"] == c.entity("note.personalCanvasNote") }) == nil, "")

	c.postExpect("POST /api/v1/me/notes（清空前1）", "/api/v1/me/notes", map[string]any{"content": c.entity("note.clearOne"), "color": c.entity("note.clearColor")}, 0)
	c.postExpect("POST /api/v1/me/notes（清空前2）", "/api/v1/me/notes", map[string]any{"content": c.entity("note.clearTwo"), "color": c.entity("note.batchColor")}, 0)
	c.delExpect("DELETE /api/v1/me/notes（清空）", "/api/v1/me/notes", 0)
	left := c.expectList("GET /api/v1/me/notes（清空后）", c.get("/api/v1/me/notes"), 0)
	c.truthy("清空个人便签后列表为空", len(left) == 0, fmt.Sprintf("剩 %d 条", len(left)))
}

func runPersonalNoteTagChecks(c *Checks) {
	tagged := c.postExpect("POST /api/v1/me/notes（带标签）", "/api/v1/me/notes", map[string]any{
		"content": c.entity("note.taggedNote"), "color": c.entity("note.taggedColor"),
	}, 0)
	tagID := numberValue(tagged["id"])
	if tagID <= 0 {
		return
	}
	c.putExpect("PUT /api/v1/me/notes/{id}/tag", fmt.Sprintf("/api/v1/me/notes/%d/tag", tagID),
		map[string]any{"tag": c.entity("note.tag")}, 0)
	rows := c.expectList("GET /api/v1/me/notes（打标签后）", c.get("/api/v1/me/notes"), 0)
	hit := findWhere(rows, func(r map[string]any) bool {
		return numberValue(r["id"]) == tagID && r["tag"] == c.entity("note.tag")
	})
	c.truthy("个人便签可打分组标签（列表带出）", hit != nil, "")

	c.putExpect("PUT /api/v1/me/notes/{id}/tag（清空）", fmt.Sprintf("/api/v1/me/notes/%d/tag", tagID),
		map[string]any{"tag": ""}, 0)
	rows = c.expectList("GET /api/v1/me/notes（清标签后）", c.get("/api/v1/me/notes"), 0)
	hit = findWhere(rows, func(r map[string]any) bool {
		return numberValue(r["id"]) == tagID && stringValue(r["tag"]) == ""
	})
	c.truthy("个人便签清空标签回到未分组", hit != nil, "")
	c.delExpect("DELETE /api/v1/me/notes/{id}", fmt.Sprintf("/api/v1/me/notes/%d", tagID), 0)
}

func runPersonalNoteBatchChecks(c *Checks) {
	b1 := c.postExpect("POST /api/v1/me/notes（批量A）", "/api/v1/me/notes", map[string]any{"content": c.entity("note.batchA"), "color": c.entity("note.batchColor")}, 0)
	b2 := c.postExpect("POST /api/v1/me/notes（批量B）", "/api/v1/me/notes", map[string]any{"content": c.entity("note.batchB"), "color": c.entity("note.batchColor")}, 0)
	id1, id2 := numberValue(b1["id"]), numberValue(b2["id"])
	deleted := c.postExpect("POST /api/v1/me/notes/batch-delete", "/api/v1/me/notes/batch-delete", map[string]any{
		"ids": []any{id1, id2},
	}, 0)
	left := c.expectList("GET /api/v1/me/notes（批量删后）", c.get("/api/v1/me/notes"), 0)
	c.truthy("个人便签批量删除（一次删多条）",
		numberValue(deleted["deleted"]) == 2 &&
			findWhere(left, func(r map[string]any) bool { return numberValue(r["id"]) == id1 }) == nil &&
			findWhere(left, func(r map[string]any) bool { return numberValue(r["id"]) == id2 }) == nil,
		fmt.Sprintf("deleted=%v", deleted["deleted"]))
}

// ---------- 项目便签墙 ----------

func runProjectNoteChecks(c *Checks) {
	report.Header("项目便签墙")
	F := c.workspaceF()

	// 项目便签批量删除
	batchContents := []string{c.entity("note.projectBatchOne"), c.entity("note.projectBatchTwo")}
	var wallBatch []int64
	for _, content := range batchContents {
		row := c.postExpect("POST "+F+"/notes（批量墙）", F+"/notes", map[string]any{
			"content": content, "color": c.entity("note.wallColor"),
			"x": 10, "y": 10, "w": 200, "h": 120,
		}, 0)
		wallBatch = append(wallBatch, numberValue(row["id"]))
	}
	deleted := c.postExpect("POST "+F+"/notes/batch-delete", F+"/notes/batch-delete", map[string]any{
		"ids": toAnyList(wallBatch),
	}, 0)
	c.truthy("项目便签批量删除（一次删多条）", numberValue(deleted["deleted"]) == 2,
		fmt.Sprintf("deleted=%v", deleted["deleted"]))

	runProjectNoteSoftDeleteChecks(c)
	runProjectNoteTagChecks(c)
	runProjectCanvasChecks(c)
	runNoteScopePermissionChecks(c)
}

func runProjectNoteSoftDeleteChecks(c *Checks) {
	F := c.workspaceF()
	wall := c.postExpect("POST "+F+"/notes", F+"/notes", map[string]any{
		"content": c.entity("note.wallContent"), "color": c.entity("note.wallColor"), "x": 20, "y": 30, "w": 240, "h": 150,
	}, 0)
	wallID := numberValue(wall["id"])
	if wallID <= 0 {
		return
	}
	c.putExpect("PUT "+F+"/notes/{id}/position", fmt.Sprintf("%s/notes/%d/position", F, wallID),
		map[string]any{"x": 50, "y": 70, "w": 300, "h": 180}, 0)
	c.delExpect("DELETE "+F+"/notes/{id}", fmt.Sprintf("%s/notes/%d", F, wallID), 0)

	gone := c.expectList("GET "+F+"notes（删后）", c.get(F+"/notes"), 0)
	c.truthy("便签软删后列表不可见", findWhere(gone, func(r map[string]any) bool {
		return numberValue(r["id"]) == wallID
	}) == nil, fmt.Sprintf("共 %d 条", len(gone)))

	c.postExpect("POST "+F+"/notes/{id}/restore", fmt.Sprintf("%s/notes/%d/restore", F, wallID), map[string]any{}, 0)
	back := c.expectList("GET "+F+"notes（恢复后）", c.get(F+"/notes"), 0)
	restored := findWhere(back, func(r map[string]any) bool { return numberValue(r["id"]) == wallID })
	c.truthy("撤销恢复后便签原样回来（含落位）",
		restored != nil && restored["content"] == c.entity("note.wallContent") &&
			numberValue(restored["x"]) == 50 && numberValue(restored["w"]) == 300,
		fmt.Sprintf("%v", restored))
	c.delExpect("DELETE "+F+"notes/{id}（收尾）", fmt.Sprintf("%s/notes/%d", F, wallID), 0)
}

func runProjectNoteTagChecks(c *Checks) {
	F := c.workspaceF()
	wallTag := c.postExpect("POST "+F+"notes（带标签）", F+"/notes", map[string]any{
		"content": c.entity("note.taggedWallNote"), "color": c.entity("note.taggedWallColor"), "x": 5, "y": 5, "w": 200, "h": 120,
	}, 0)
	tagID := numberValue(wallTag["id"])
	if tagID <= 0 {
		return
	}
	c.putExpect("PUT "+F+"notes/{id}/tag", fmt.Sprintf("%s/notes/%d/tag", F, tagID),
		map[string]any{"tag": c.entity("note.wallTag")}, 0)
	rows := c.expectList("GET "+F+"notes（打标签后）", c.get(F+"/notes"), 0)
	hit := findWhere(rows, func(r map[string]any) bool {
		return numberValue(r["id"]) == tagID && r["tag"] == "风险"
	})
	c.truthy("项目便签可打分组标签（列表带出）", hit != nil, "")

	c.putExpect("PUT "+F+"notes/{id}/tag（清空）", fmt.Sprintf("%s/notes/%d/tag", F, tagID),
		map[string]any{"tag": ""}, 0)
	rows = c.expectList("GET "+F+"notes（清标签后）", c.get(F+"/notes"), 0)
	hit = findWhere(rows, func(r map[string]any) bool {
		return numberValue(r["id"]) == tagID && stringValue(r["tag"]) == ""
	})
	c.truthy("项目便签清空标签回到未分组", hit != nil, "")
	c.delExpect("DELETE "+F+"notes/{id}", fmt.Sprintf("%s/notes/%d", F, tagID), 0)
}

func runProjectCanvasChecks(c *Checks) {
	report.Header("便签墙画布")
	F := c.workspaceF()

	make := c.postExpect("POST "+F+"canvases", F+"/canvases", map[string]any{"name": c.entity("note.canvas")}, 0)
	makeID := numberValue(make["id"])
	canvases := c.expectList("GET "+F+"canvases", c.get(F+"/canvases"), 0)
	named := findWhere(canvases, func(r map[string]any) bool { return r["name"] == c.entity("note.canvas") })
	c.truthy("便签墙可建多个（默认 + 新建）", len(canvases) >= 2 && named != nil,
		fmt.Sprintf("共 %d 个", len(canvases)))

	// 一键清空当前便签墙
	canvasID := int64(0)
	if len(canvases) > 0 {
		canvasID = numberValue(canvases[0]["id"])
	}
	c.postExpect("POST "+F+"notes（墙便签1）", F+"/notes", map[string]any{
		"content": c.entity("note.clearNoteOne"), "color": c.entity("note.clearWallColor"), "x": 10, "y": 20, "canvasId": canvasID,
	}, 0)
	c.postExpect("POST "+F+"notes（墙便签2）", F+"/notes", map[string]any{
		"content": c.entity("note.clearNoteTwo"), "color": c.entity("note.wallColor"), "canvasId": canvasID,
	}, 0)
	c.delExpect("DELETE "+F+"notes?canvas=（清空）", fmt.Sprintf("%s/notes?canvas=%d", F, canvasID), 0)
	wallLeft := c.expectList("GET "+F+"notes?canvas=（清空后）", c.get(fmt.Sprintf("%s/notes?canvas=%d", F, canvasID)), 0)
	c.truthy("清空便签墙后该画布列表为空", len(wallLeft) == 0, fmt.Sprintf("剩 %d 条", len(wallLeft)))

	// 「当前项目」只读聚合
	projectResp, err := c.client.PostJSON(c.base+F+"/project-canvases",
		map[string]any{"name": c.entity("note.projectCanvas")}, c.auth())
	code := -1
	if err == nil {
		code = httpCode(projectResp)
	}
	c.truthy("「当前项目」便签墙不可新建（只读聚合，1004）", code == 1004, fmt.Sprintf("code=%d", code))

	projList := c.expectList("GET "+F+"project-canvases", c.get(F+"/project-canvases"), 0)
	c.truthy("「当前项目」聚合列出本项目各工作类型的便签墙",
		findWhere(projList, func(r map[string]any) bool { return r["name"] == c.entity("note.canvas") }) != nil,
		fmt.Sprintf("共 %d 个", len(projList)))

	if makeID > 0 {
		c.postExpect("POST "+F+"notes（聚合用）", F+"/notes", map[string]any{
			"content": c.entity("note.aggregateNote"), "color": c.entity("note.colorEdited"), "canvasId": makeID,
		}, 0)
		projNotes := c.expectList("GET "+F+"project-notes?canvas=", c.get(fmt.Sprintf("%s/project-notes?canvas=%d", F, makeID)), 0)
		c.truthy("「当前项目」按画布聚合便签",
			findWhere(projNotes, func(r map[string]any) bool { return r["content"] == c.entity("note.aggregateNote") }) != nil,
			fmt.Sprintf("共 %d 条", len(projNotes)))

		// 手绘层
		c.putExpect("PUT "+F+"canvases/{id}/strokes", fmt.Sprintf("%s/canvases/%d/strokes", F, makeID),
			map[string]any{"strokes": []any{map[string]any{
				"color": c.entity("note.strokeColor"), "width": c.entityInt("note.strokeWidth"),
				"points": []any{[]any{0, 0}, []any{10, 10}, []any{20, 0}},
			}}}, 0)
		strokes := c.getExpect("GET "+F+"canvases/{id}/strokes", fmt.Sprintf("%s/canvases/%d/strokes", F, makeID), 0)
		c.truthy("便签墙手绘层可存可读", len(listOf(strokes["strokes"])) == 1,
			fmt.Sprintf("%d 笔", len(listOf(strokes["strokes"]))))
		c.delExpect("DELETE "+F+"canvases/{id}", fmt.Sprintf("%s/canvases/%d", F, makeID), 0)
	}
}

// runNoteScopePermissionChecks 三套权限点不同：board:view 可用；项目级 / 个人级各 1003。
func runNoteScopePermissionChecks(c *Checks) {
	F := c.workspaceF()
	role := c.postAcceptAny("POST /api/v1/roles（BOARD_VIEW_ONLY）", "/api/v1/roles", map[string]any{
		"code": "BOARD_VIEW_ONLY", "name": "只看板",
	}, 0, 1005) // 1005 = 已存在（重复跑时的合法结果，见 postAcceptAny）
	roleID := numberValue(role["id"])
	if roleID <= 0 {
		// 已存在 → 从列表按 code 查回 id，后面的授权断言才接得上
		for _, r := range c.expectList("GET /api/v1/roles（找 BOARD_VIEW_ONLY）", c.get("/api/v1/roles"), 0) {
			if r["code"] == "BOARD_VIEW_ONLY" {
				roleID = numberValue(r["id"])
				break
			}
		}
	}
	if roleID > 0 {
		c.postExpect("POST /api/v1/roles/{id}/permissions", fmt.Sprintf("/api/v1/roles/%d/permissions", roleID),
			map[string]any{"permissionCodes": []any{"board:view"}}, 0)
	}
	c.postExpect("POST /api/v1/users（board-viewer）", "/api/v1/users", map[string]any{
		"username": "board-viewer", "password": "Viewer@123456", "nickname": "只看板",
		"roles": []any{"BOARD_VIEW_ONLY"},
	}, 0)
	gate := c.probeLogin(map[string]any{"username": "board-viewer", "password": "Viewer@123456"})
	gateToken := stringValue(gate.Data["accessToken"])
	if gateToken == "" {
		return
	}
	gateAuth := map[string]string{"Authorization": "Bearer " + gateToken}
	codeOf := func(path string) int {
		resp, err := c.client.Get(c.base+path, gateAuth)
		if err != nil {
			return -1
		}
		return httpCode(resp)
	}
	typeOK := codeOf(F + "/canvases")
	projDenied := codeOf(F + "/project-canvases")
	noteDenied := codeOf("/api/v1/me/notes")
	c.truthy("便签墙三作用域权限不同（board:view 可用；项目级 / 个人级各 1003）",
		typeOK == 0 && projDenied == 1003 && noteDenied == 1003,
		fmt.Sprintf("type=%d project=%d note=%d", typeOK, projDenied, noteDenied))
}

// ---------- 会议 ----------

func runMeetingChecks(c *Checks) {
	report.Header("会议管理")
	F := c.workspaceF()

	meeting := c.postExpect("POST "+F+"meetings", F+"/meetings", map[string]any{
		"title": c.entity("meeting.title"), "type": c.entity("meeting.type"), "startTime": c.entity("meeting.startTime"), "attendees": c.entity("meeting.attendees"),
	}, 0)
	mid := numberValue(meeting["id"])
	c.truthy("会议可新建（返回 id）", mid > 0, fmt.Sprintf("%v", meeting))
	if mid <= 0 {
		return
	}
	listed := c.expectList("GET "+F+"meetings", c.get(F+"/meetings"), 0)
	c.truthy("会议可列出（含刚建的）", findWhere(listed, func(r map[string]any) bool {
		return numberValue(r["id"]) == mid && r["title"] == c.entity("meeting.title")
	}) != nil, "")

	c.putExpect("PUT "+F+"meetings/{id}", fmt.Sprintf("%s/meetings/%d", F, mid), map[string]any{
		"title": c.entity("meeting.titleEdited"), "status": c.entity("meeting.status"), "type": c.entity("meeting.type"),
	}, 0)
	after := findWhere(c.expectList("GET "+F+"meetings（改后）", c.get(F+"/meetings"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == mid })
	c.truthy("会议可编辑（标题 + 状态）",
		after["title"] == c.entity("meeting.titleEdited") && after["status"] == c.entity("meeting.status"), fmt.Sprintf("%v", after))

	c.putExpect("PUT "+F+"meetings/{id}/minutes", fmt.Sprintf("%s/meetings/%d/minutes", F, mid), map[string]any{
		"content": c.entity("meeting.minutesContent"), "decisions": c.entity("meeting.minutesDecisions"), "actionItems": c.entity("meeting.minutesActionItems"),
	}, 0)
	minutes := c.getExpect("GET "+F+"meetings/{id}/minutes", fmt.Sprintf("%s/meetings/%d/minutes", F, mid), 0)
	c.truthy("会议纪要可存可读（正文 / 决议 / 行动项）",
		minutes["exists"] == true && strings.Contains(stringValue(minutes["content"]), "结论 OK") &&
			minutes["decisions"] == c.entity("meeting.minutesDecisions") && minutes["actionItems"] == c.entity("meeting.minutesActionItems"),
		fmt.Sprintf("%v", minutes))

	c.delExpect("DELETE "+F+"meetings/{id}", fmt.Sprintf("%s/meetings/%d", F, mid), 0)
	left := findWhere(c.expectList("GET "+F+"meetings（删后）", c.get(F+"/meetings"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == mid })
	c.truthy("会议可删除（软删后列表不含）", left == nil, "")
}

// ---------- 日历日程 ----------

func runScheduleChecks(c *Checks) {
	report.Header("日历日程")
	F := c.workspaceF()

	category := c.postExpect("POST "+F+"schedule-categories", F+"/schedule-categories", map[string]any{
		"name": c.entity("schedule.category"), "color": c.entity("note.strokeColor"),
	}, 0)
	cid := numberValue(category["id"])
	c.truthy("日程分类可新建（返回 id）", cid > 0, fmt.Sprintf("%v", category))
	if cid <= 0 {
		return
	}
	cats := c.expectList("GET "+F+"schedule-categories", c.get(F+"/schedule-categories"), 0)
	c.truthy("日程分类可列出", findWhere(cats, func(r map[string]any) bool {
		return numberValue(r["id"]) == cid
	}) != nil, "")

	solar := c.postExpect("POST "+F+"schedules（阳历）", F+"/schedules", map[string]any{
		"title": c.entity("schedule.solarTitle"), "startDate": c.entity("schedule.solarStartDate"),
		"endDate":    c.entity("schedule.solarEndDate"),
		"categoryId": cid, "countdown": true,
	}, 0)
	lunar := c.postExpect("POST "+F+"schedules（农历）", F+"/schedules", map[string]any{
		"title": c.entity("schedule.lunarTitle"), "startDate": c.entity("schedule.solarStartDate"),
		"lunar": true, "lunarMd": c.entity("schedule.lunarMd"),
	}, 0)
	solarID, lunarID := numberValue(solar["id"]), numberValue(lunar["id"])
	c.truthy("日程可新建（阳历 / 农历各一）", solarID > 0 && lunarID > 0, "")

	rows := c.expectList("GET "+F+"schedules", c.get(F+"/schedules"), 0)
	byID := indexByID(rows)
	c.truthy("日程带出分类 / 阳历起止 / 倒数日标记",
		numberValue(byID[solarID]["categoryId"]) == cid && byID[solarID]["endDate"] == c.entity("schedule.solarEndDate") &&
			numberValue(byID[solarID]["countdown"]) == 1,
		fmt.Sprintf("%v", byID[solarID]))
	c.truthy("日程带出农历标记与农历月日",
		numberValue(byID[lunarID]["lunar"]) == 1 && byID[lunarID]["lunarMd"] == c.entity("schedule.lunarMd"),
		fmt.Sprintf("%v", byID[lunarID]))

	c.putExpect("PUT "+F+"schedules/{id}", fmt.Sprintf("%s/schedules/%d", F, lunarID), map[string]any{
		"title": c.entity("schedule.lunarTitleEdited"), "startDate": c.entity("schedule.solarStartDate"),
		"lunar": true, "lunarMd": c.entity("schedule.lunarMdEdited"),
	}, 0)
	updated := findWhere(c.expectList("GET "+F+"schedules（改后）", c.get(F+"/schedules"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == lunarID })
	c.truthy("日程可编辑（农历月日随之更新）",
		updated["title"] == c.entity("schedule.lunarTitleEdited") && updated["lunarMd"] == c.entity("schedule.lunarMdEdited"),
		fmt.Sprintf("%v", updated))

	filtered := c.expectList("GET "+F+"schedules?categoryId=", c.get(fmt.Sprintf("%s/schedules?categoryId=%d", F, cid)), 0)
	allMatch := len(filtered) > 0
	for _, r := range filtered {
		if numberValue(r["categoryId"]) != cid {
			allMatch = false
		}
	}
	c.truthy("日程可按分类筛选", allMatch, fmt.Sprintf("命中 %d 条", len(filtered)))

	runScheduleScopeChecks(c, cid, solarID, lunarID)
}

func runScheduleScopeChecks(c *Checks, cid, solarID, lunarID int64) {
	F := c.workspaceF()
	annual := c.postExpect("POST "+F+"schedules（周年）", F+"/schedules", map[string]any{
		"title": c.entity("schedule.annualTitle"), "startDate": c.entity("schedule.annualStartDate"), "annual": true,
	}, 0)
	annualID := numberValue(annual["id"])
	annualRow := findWhere(c.expectList("GET "+F+"schedules", c.get(F+"/schedules"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == annualID })
	// 注意：早期设计的「纬度 scope」**已废弃**——与「分类」合并成一个字段 categoryId，
	// pm_schedule_ext 里遗留的 scope 列不再读写，GET 也只支持 categoryId 筛选
	// （见 ScheduleList 的类注释）。Python 版 smoke_wall 仍在断 ?scope=WORK 等，已不成立。
	c.truthy("日程可建纪念日（列表带年度重现标记）",
		numberValue(annualRow["annual"]) == 1, fmt.Sprintf("%v", annualRow))

	// 当前真实能力：按分类筛（见上方 runScheduleChecks 的「可按分类筛选」）
	categoryRows := c.expectList("GET "+F+"schedules?categoryId=（周年不应命中）",
		c.get(fmt.Sprintf("%s/schedules?categoryId=%d", F, cid)), 0)
	c.truthy("按分类筛选不含未分类的纪念日",
		findWhere(categoryRows, func(r map[string]any) bool { return numberValue(r["id"]) == annualID }) == nil,
		fmt.Sprintf("分类内 %d 条", len(categoryRows)))

	runWorkdayChecks(c)
	runScheduleDeleteChecks(c, cid, solarID, lunarID)
}

func runWorkdayChecks(c *Checks) {
	F := c.workspaceF()
	c.postExpect("POST "+F+"workdays", F+"/workdays", map[string]any{
		"date": c.entity("schedule.workdayDate"),
		"kind": c.entity("schedule.workdayKind"), "name": c.entity("schedule.workdayName"),
	}, 0)
	hit := findWhere(c.expectList("GET "+F+"workdays?year=2026", c.get(F+"/workdays?year=2026"), 0),
		func(r map[string]any) bool { return r["date"] == c.entity("schedule.workdayDate") })
	c.truthy("工作日覆盖可登记并按年查询", hit != nil && hit["kind"] == c.entity("schedule.workdayKind"), fmt.Sprintf("%v", hit))

	c.delExpect("DELETE "+F+"workdays/"+c.entity("schedule.workdayDate"),
		F+"/workdays/"+c.entity("schedule.workdayDate"), 0)
	gone := findWhere(c.expectList("GET "+F+"workdays?year=2026（删后）", c.get(F+"/workdays?year=2026"), 0),
		func(r map[string]any) bool { return r["date"] == c.entity("schedule.workdayDate") })
	c.truthy("工作日覆盖可删除（恢复默认规则）", gone == nil, "")
}

func runScheduleDeleteChecks(c *Checks, cid, solarID, lunarID int64) {
	F := c.workspaceF()
	c.delExpect("DELETE "+F+"schedules/{id}", fmt.Sprintf("%s/schedules/%d", F, solarID), 0)
	left := findWhere(c.expectList("GET "+F+"schedules（删日后）", c.get(F+"/schedules"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == solarID })
	c.truthy("日程可删除（软删后列表不含）", left == nil, "")

	c.delExpect("DELETE "+F+"schedule-categories/{id}", fmt.Sprintf("%s/schedule-categories/%d", F, cid), 0)
	afterDelete := findWhere(c.expectList("GET "+F+"schedules（删分类后）", c.get(F+"/schedules"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == lunarID })
	c.truthy("删除分类后引用它的日程回到「未分类」",
		afterDelete != nil && afterDelete["categoryId"] == nil, fmt.Sprintf("%v", afterDelete))
	c.delExpect("DELETE "+F+"schedules/{id}（农历）", fmt.Sprintf("%s/schedules/%d", F, lunarID), 0)
}

// ---------- 卡片协作 ----------

func runCardCollabChecks(c *Checks) {
	report.Header("卡片协作")
	F := c.workspaceF()

	board := c.getExpect("GET "+F+"board", F+"/board", 0)
	lane := firstLane(board)
	if lane == nil {
		return
	}
	card := c.postExpect("POST "+F+"todos", F+"/todos", map[string]any{
		"laneId": lane["id"], "title": c.entity("card.title"),
	}, 0)
	tid := numberValue(card["id"])
	if tid <= 0 {
		return
	}

	posted := c.postExpect("POST "+F+"todos/{id}/comments", fmt.Sprintf("%s/todos/%d/comments", F, tid),
		map[string]any{"content": c.entity("card.comment")}, 0)
	commentID := numberValue(posted["id"])
	// mentions 是**字符串数组**（用户名），不是对象数组
	mentionNames := stringList(posted["mentions"])
	c.truthy("卡片评论可发表并抽出 @提及",
		commentID > 0 && len(mentionNames) == 2 &&
			containsString(mentionNames, c.entity("card.mentionOne")) && containsString(mentionNames, c.entity("card.mentionTwo")),
		fmt.Sprintf("%v", mentionNames))

	listed := c.expectList("GET "+F+"todos/{id}/comments", c.get(fmt.Sprintf("%s/todos/%d/comments", F, tid)), 0)
	hit := findWhere(listed, func(r map[string]any) bool {
		return numberValue(r["id"]) == commentID && r["author"] != nil
	})
	c.truthy("卡片评论可列出（带作者）", hit != nil, fmt.Sprintf("共 %d 条", len(listed)))

	activity := c.expectList("GET "+F+"todos/{id}/activity", c.get(fmt.Sprintf("%s/todos/%d/activity", F, tid)), 0)
	kinds := map[string]bool{}
	for _, a := range activity {
		kinds[stringValue(a["kind"])] = true
	}
	c.truthy("卡片活动流记录「创建 + 评论」", kinds["CREATED"] && kinds["COMMENTED"],
		fmt.Sprintf("%v", kinds))

	c.delExpect("DELETE "+F+"todos/{id}/comments/{cid}", fmt.Sprintf("%s/todos/%d/comments/%d", F, tid, commentID), 0)
	stillThere := findWhere(c.expectList("GET "+F+"todos/{id}/comments（删后）",
		c.get(fmt.Sprintf("%s/todos/%d/comments", F, tid)), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == commentID })
	c.truthy("评论可删除（软删后列表不含）", stillThere == nil, "")

	runCardWorklogChecks(c, tid)
}

func runCardWorklogChecks(c *Checks, tid int64) {
	F := c.workspaceF()
	logged := c.postExpect("POST "+F+"todos/{id}/worklogs", fmt.Sprintf("%s/todos/%d/worklogs", F, tid),
		map[string]any{"hours": c.entityFloat("card.worklogHours"), "note": c.entity("card.worklogNote"),
			"workDate": c.entity("card.worklogDate")}, 0)
	logID := numberValue(logged["id"])
	c.truthy("卡片工时可登记", logID > 0, fmt.Sprintf("%v", logged))

	wl := c.getExpect("GET "+F+"todos/{id}/worklogs", fmt.Sprintf("%s/todos/%d/worklogs", F, tid), 0)
	items := listOf(wl["items"])
	wantHours := c.entityFloat("card.worklogHours")
	c.truthy("卡片工时合计正确（2.5）",
		math.Abs(numberValueFloat(wl["totalHours"])-wantHours) < 0.001 && len(items) > 0 &&
			math.Abs(numberValueFloat(items[0]["hours"])-wantHours) < 0.001,
		fmt.Sprintf("total=%v", wl["totalHours"]))

	c.delExpect("DELETE "+F+"todos/{id}/worklogs/{lid}", fmt.Sprintf("%s/todos/%d/worklogs/%d", F, tid, logID), 0)
	wl2 := c.getExpect("GET "+F+"todos/{id}/worklogs（删后）", fmt.Sprintf("%s/todos/%d/worklogs", F, tid), 0)
	c.truthy("删除工时后合计归零", math.Abs(numberValueFloat(wl2["totalHours"])) < 0.001,
		fmt.Sprintf("total=%v", wl2["totalHours"]))
}

// ---------- 看板分享 / 导入导出 ----------

func runBoardShareChecks(c *Checks) {
	report.Header("看板分享")
	F := c.workspaceF()

	share := c.postExpect("POST "+F+"board/share", F+"/board/share", map[string]any{}, 0)
	token := stringValue(share["token"])
	c.truthy("看板分享可生成 token", token != "", fmt.Sprintf("%v", share))
	if token == "" {
		return
	}
	again := c.postExpect("POST "+F+"board/share（复用）", F+"/board/share", map[string]any{}, 0)
	c.truthy("分享 token 可复用（再次 GET 拿同一个）", stringValue(again["token"]) == token, "")

	public, err := c.client.Get(c.base+"/api/v1/public/board/"+token, nil)
	publicCode := -1
	if err == nil {
		publicCode = httpCode(public)
	}
	c.truthy("匿名可读看板分享（含阶段）",
		publicCode == 0 && len(listOf(viewOf(public).Data["lanes"])) > 0, fmt.Sprintf("code=%d", publicCode))

	c.delExpect("DELETE "+F+"board/share", F+"/board/share", 0)
	revoked, err := c.client.Get(c.base+"/api/v1/public/board/"+token, nil)
	revokedCode := -1
	if err == nil {
		revokedCode = httpCode(revoked)
	}
	c.truthy("撤销分享后匿名读取失效（1004）", revokedCode == 1004, fmt.Sprintf("code=%d", revokedCode))
}

func runBoardIoChecks(c *Checks) {
	report.Header("看板导入导出")
	F := c.workspaceF()

	exported := c.getExpect("GET "+F+"board/export", F+"/board/export", 0)
	c.truthy("看板可导出（含阶段）", len(listOf(exported["lanes"])) > 0, "")

	imp := c.postExpect("POST "+F+"board/import", F+"/board/import", map[string]any{
		"mode": "MERGE",
		"lanes": []any{map[string]any{
			"name":  c.entity("boardIo.importLane"),
			"todos": []any{map[string]any{"title": c.entity("boardIo.importCardTitle"), "priority": c.entity("boardIo.importPriority"), "tags": []any{"导入"}}},
		}},
	}, 0)
	c.truthy("看板可合并导入（阶段 + 卡片计数）",
		numberValue(imp["lanes"]) == 1 && numberValue(imp["todos"]) == 1, fmt.Sprintf("%v", imp))

	board := c.getExpect("GET "+F+"board（导入后）", F+"/board", 0)
	found := false
	for _, t := range todoTitles(board) {
		if t == c.entity("boardIo.importCardTitle") {
			found = true
		}
	}
	c.truthy("导入的卡片出现在看板上", found, "")
}

// ---------- 项目 Webhook ----------

func runWebhookChecks(c *Checks) {
	report.Header("项目 Webhook")
	F := c.workspaceF()

	// 打不通的地址：触发后落 FAILED 记录（不算假成功）
	hook := c.postExpect("POST "+F+"webhooks", F+"/webhooks", map[string]any{
		"url": "http://127.0.0.1:9/nowhere", "events": "todo.created",
	}, 0)
	hookID := numberValue(hook["id"])
	c.truthy("Webhook 可新建", hookID > 0, fmt.Sprintf("%v", hook))
	if hookID <= 0 {
		return
	}
	board := c.getExpect("GET "+F+"board", F+"/board", 0)
	if lane := firstLane(board); lane != nil {
		c.postExpect("POST "+F+"todos（webhook 触发）", F+"/todos", map[string]any{
			"laneId": lane["id"], "title": c.entity("webhook.triggerCardTitle"),
		}, 0)
	}
	recs := c.expectList("GET "+F+"webhook-records", c.get(F+"/webhook-records"), 0)
	hit := findWhere(recs, func(r map[string]any) bool {
		return r["event"] == "todo.created" && r["status"] == "FAILED"
	})
	c.truthy("Webhook 触发后落投递记录（打不通=FAILED）", hit != nil, fmt.Sprintf("共 %d 条", len(recs)))

	c.delExpect("DELETE "+F+"webhooks/{id}", fmt.Sprintf("%s/webhooks/%d", F, hookID), 0)
	left := findWhere(c.expectList("GET "+F+"webhooks（删后）", c.get(F+"/webhooks"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == hookID })
	c.truthy("Webhook 可删除", left == nil, "")
}

// ---------- 知识库 ----------

func runKnowledgeChecks(c *Checks) {
	report.Header("知识库")
	F := c.workspaceF()

	entry := c.postExpect("POST "+F+"knowledge", F+"/knowledge", map[string]any{
		"kind": c.entity("knowledge.pitfallKind"), "title": c.entity("knowledge.title"),
		"content": c.entity("knowledge.content"), "tags": c.entity("knowledge.tags"),
	}, 0)
	kid := numberValue(entry["id"])
	c.truthy("知识库条目可新建", kid > 0, fmt.Sprintf("%v", entry))
	if kid <= 0 {
		return
	}
	pitfalls := c.expectList("GET "+F+"knowledge?kind=PITFALL", c.get(F+"/knowledge?kind="+c.entity("knowledge.pitfallKind")), 0)
	c.truthy("知识库按类型列出（含标签）", findWhere(pitfalls, func(r map[string]any) bool {
		return numberValue(r["id"]) == kid && r["tags"] == "回归,环境"
	}) != nil, "")
	faq := c.expectList("GET "+F+"knowledge?kind=FAQ", c.get(F+"/knowledge?kind="+c.entity("knowledge.faqKind")), 0)
	c.truthy("知识库按类型过滤（FAQ 里看不到）", findWhere(faq, func(r map[string]any) bool {
		return numberValue(r["id"]) == kid
	}) == nil, "")

	det := c.getExpect("GET "+F+"knowledge/{id}", fmt.Sprintf("%s/knowledge/%d", F, kid), 0)
	c.truthy("知识库详情带回正文 + 浏览数 +1",
		strings.Contains(stringValue(det["content"]), "细节") && numberValue(det["views"]) == 1,
		fmt.Sprintf("%v", det))

	lk := c.postExpect("POST "+F+"knowledge/{id}/like", fmt.Sprintf("%s/knowledge/%d/like", F, kid),
		map[string]any{}, 0)
	c.truthy("知识库可点赞（计数 +1）", lk["liked"] == true && numberValue(lk["likes"]) == 1, fmt.Sprintf("%v", lk))
	lk2 := c.postExpect("POST "+F+"knowledge/{id}/like（取消）", fmt.Sprintf("%s/knowledge/%d/like", F, kid),
		map[string]any{}, 0)
	c.truthy("再次点赞=取消（计数归零）", lk2["liked"] == false && numberValue(lk2["likes"]) == 0, fmt.Sprintf("%v", lk2))

	c.delExpect("DELETE "+F+"knowledge/{id}", fmt.Sprintf("%s/knowledge/%d", F, kid), 0)
	left := findWhere(c.expectList("GET "+F+"knowledge（删后）", c.get(F+"/knowledge"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == kid })
	c.truthy("知识库条目可删除（软删后列表不含）", left == nil, "")

	custom := c.postExpect("POST "+F+"knowledge（自定义类型）", F+"/knowledge", map[string]any{
		"kind": c.entity("knowledge.runbookKind"), "title": c.entity("knowledge.customTitle"), "content": "x",
	}, 0)
	customID := numberValue(custom["id"])
	runbooks := c.expectList("GET "+F+"knowledge?kind=RUNBOOK", c.get(F+"/knowledge?kind="+c.entity("knowledge.runbookKind")), 0)
	c.truthy("知识库条目类型可自定义（自定义 kind 被接受）",
		customID > 0 && findWhere(runbooks, func(r map[string]any) bool {
			return numberValue(r["id"]) == customID
		}) != nil, "")
	if customID > 0 {
		c.delExpect("DELETE "+F+"knowledge/{id}（自定义）", fmt.Sprintf("%s/knowledge/%d", F, customID), 0)
	}
}

// ---------- 问题分析（诊断） ----------

func runDiagChecks(c *Checks) {
	report.Header("问题分析")
	F := c.workspaceF()

	caseRow := c.postExpect("POST "+F+"diag-cases", F+"/diag-cases", map[string]any{
		"title": c.entity("diagnosis.caseTitle"), "symptom": c.entity("diagnosis.symptom"),
	}, 0)
	cid := numberValue(caseRow["id"])
	c.truthy("分析案可新建", cid > 0, fmt.Sprintf("%v", caseRow))
	if cid <= 0 {
		return
	}
	c.postExpect("POST "+F+"diag-cases/{id}/clues", fmt.Sprintf("%s/diag-cases/%d/clues", F, cid), map[string]any{
		"kind":    c.entity("diagnosis.clueKind"),
		"title":   c.entity("diagnosis.clueTitle"),
		"content": c.entity("diagnosis.clueContent"),
	}, 0)
	clues := c.expectList("GET "+F+"diag-cases/{id}/clues", c.get(fmt.Sprintf("%s/diag-cases/%d/clues", F, cid)), 0)
	c.truthy("线索可汇总（含 AWR 片段）", len(clues) == 1, fmt.Sprintf("共 %d 条", len(clues)))

	ana := c.getExpect("GET "+F+"diag-cases/{id}/analysis", fmt.Sprintf("%s/diag-cases/%d/analysis", F, cid), 0)
	matched := listOf(ana["matched"])
	names := make([]string, 0, len(matched))
	for _, m := range matched {
		names = append(names, stringValue(m["name"]))
	}
	fullScan := false
	hardParse := false
	for _, n := range names {
		if strings.Contains(n, c.entity("diagnosis.matchFullScan")) {
			fullScan = true
		}
		if strings.Contains(n, c.entity("diagnosis.matchHardParse")) {
			hardParse = true
		}
	}
	c.truthy("分析按规则命中（全表扫描 / 硬解析）", fullScan && hardParse, fmt.Sprintf("%v", names))
	first := firstOrNil(matched)
	c.truthy("分析结果带回建议文本", first != nil && strings.TrimSpace(stringValue(first["advice"])) != "",
		fmt.Sprintf("%v", first))

	rules := c.expectList("GET /api/v1/diag-rules", c.get("/api/v1/diag-rules"), 0)
	c.truthy("规则库首次读取自动种入内置规则", len(rules) >= 10, fmt.Sprintf("共 %d 条", len(rules)))

	c.delExpect("DELETE "+F+"diag-cases/{id}", fmt.Sprintf("%s/diag-cases/%d", F, cid), 0)
	left := findWhere(c.expectList("GET "+F+"diag-cases（删后）", c.get(F+"/diag-cases"), 0),
		func(r map[string]any) bool { return numberValue(r["id"]) == cid })
	c.truthy("分析案可删除（软删后列表不含）", left == nil, "")
}

// ---------- 工作汇报：季报 / 年报 ----------

func runWorklogKindChecks(c *Checks) {
	report.Header("工作汇报类型")
	F := c.workspaceF()

	for _, tc := range []struct{ kind, period string }{
		{c.entity("worklog.quarterlyKind"), c.entity("worklog.quarterlyPeriod")},
		{c.entity("worklog.yearlyKind"), c.entity("worklog.yearlyPeriod")},
	} {
		created := c.postExpect("POST "+F+"worklogs（"+tc.kind+"）", F+"/worklogs", map[string]any{
			"kind": tc.kind, "period": tc.period, "title": "冒烟-" + tc.kind,
		}, 0)
		id := numberValue(created["id"])
		listed := findWhere(c.expectList("GET "+F+"worklogs?kind="+tc.kind, c.get(F+"/worklogs?kind="+tc.kind), 0),
			func(r map[string]any) bool {
				return r["kind"] == tc.kind && r["period"] == tc.period
			})
		c.truthy(fmt.Sprintf("工作汇报支持 %s（周期 %s）", tc.kind, tc.period), id > 0 && listed != nil, "")
		if id > 0 {
			c.delExpect("DELETE "+F+"worklogs/{id}", fmt.Sprintf("%s/worklogs/%d", F, id), 0)
		}
	}
}

// ---------- 小工具 ----------

// stringList 把 JSON 数组（元素为字符串）取成 []string。
func stringList(v any) []string {
	list, ok := v.([]any)
	if !ok {
		return nil
	}
	out := make([]string, 0, len(list))
	for _, item := range list {
		if s, ok := item.(string); ok {
			out = append(out, s)
		}
	}
	return out
}

func toAnyList(ids []int64) []any {
	out := make([]any, 0, len(ids))
	for _, id := range ids {
		if id > 0 {
			out = append(out, id)
		}
	}
	return out
}

func numberValueFloat(v any) float64 {
	if n, ok := v.(float64); ok {
		return n
	}
	return 0
}
