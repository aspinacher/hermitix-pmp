package tasks

import (
	"encoding/json"
	"fmt"
	"math"
	"strconv"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// lifecycle 域冒烟（LC-01~10，管理轮骨架：立项→干系人→需求/RTM→评审/基线→迭代/工时
// →风险/变更→发布→值班/事件→验收→复盘）。
//
// **为什么挂在 platform 批次**：smoke_map 已声明 "lifecycle": {"platform"}（插件 → 批次
// 的多对多映射，S-214），且 platform 批次本就带项目域调用（runRbacChecks 直打
// {workspaceF}/cases）——lifecycle 是项目域路由（/api/v1/projects/{slug}/{workType}/...），
// 故在 runPlatformChecks 末尾追加执行即可，与映射表一致、零注册成本。单跑本组用
// `--only infra,platform`（项目与系统由 infra 批次建，platform 单跑没有项目上下文）。
//
// **清场口径**（对齐 ops 的清场模式 + 本域路由现实）：
//   - 有删除路由的对象（立项单/干系人/需求/评审记录）→ 用完即删，不留残余；
//   - 无删除路由的对象（迭代/风险/变更/发布/排班/事件/验收单/复盘/基线——设计册 §三
//     「登记册与时点结论留痕」语义）→ 按**稳定键复用**（迭代按名 / 风险按描述 /
//     复盘按标题 / 基线按 (对象,tag)），每轮覆盖回同一状态，不随轮次堆积；
//   - 编号类新建对象（变更 CHG-n / 事件 EVT-n / 验收单）不可删且无唯一键，每轮至多
//     +1 条；标准全量链路每轮先删项目再重建（resetSmokeData），不会跨轮累积。
//
// **编号断言口径**：REQ-/CHG-/EVT- 序号是 count(1)+1 口径（sql/lc-*.sql nextCode），
// 删过数据会回退、--keep 复跑会递增——断言锚「前缀合法 + 序号≥1」，不锚具体值。
//
// **已知后端问题**（2026-11-23 冒烟实测，待后端修复）：PUT .../charters/{id}/milestones
// 必 500（code=1007）——MilestoneSync 传 6 个参数而 milestone.insert 只有 5 个占位符
// （values (?, ?, ?, 'PENDING', ?, ?)，实测报 Parameter index out of range (6 > 5)）。
// 对应检查项如实失败，后端修复后自愈；冒烟侧不放宽期望码（不硬凑）。

const (
	// 冒烟自建对象统一「冒烟」前缀（清理口径见 tools/fixtures/entities.yaml 头注）
	lcCharterTitle   = "冒烟立项单-LC01"
	lcCharterTitleSt = "冒烟立项单-LC02干系人"
	lcSprintName     = "冒烟迭代-LC05"
	lcSprintStart    = "2026-11-20"
	lcSprintEnd      = "2026-11-30"
	lcRiskDesc       = "冒烟风险-LC06：高并发场景下游超时"
	lcReleaseVersion = "冒烟发布-LC07-v1"
	lcReviewRef      = "smoke-design-ref-v1" // 进查询串的评审对象引用，保持 ASCII 免转码
	lcRetroTitle     = "冒烟复盘-LC10"
)

// runLifecycleChecks 跑 lifecycle 域冒烟：10 个功能点各一组，按管理轮时序排布，
// 前序组的产出供后续组挂接（如 LC-06 的风险/变更供 LC-10 挂素材）。
func runLifecycleChecks(c *Checks) {
	runLifecycleCharterChecks(c)
	runLifecycleStakeholderChecks(c)
	runLifecycleRequirementChecks(c)
	runLifecycleReviewBaselineChecks(c)
	runLifecycleSprintChecks(c)
	runLifecycleRiskChangeChecks(c)
	runLifecycleReleaseChecks(c)
	runLifecycleDutyEventChecks(c)
	runLifecycleAcceptanceChecks(c)
	runLifecycleRetroChecks(c)
}

// ---------- 小工具（lifecycle 组内共用） ----------

// lcCodeSeq 解析「前缀-序号」自动编号（REQ-1 / CHG-2 / EVT-3）；前缀不符或序号 <1 返回 -1。
// 编号是 count(1)+1 口径，删数据会回退、复跑会递增，故只锚「前缀合法 + 序号≥1」。
func lcCodeSeq(code, prefix string) int64 {
	if !strings.HasPrefix(code, prefix) {
		return -1
	}
	n, err := strconv.ParseInt(strings.TrimPrefix(code, prefix), 10, 64)
	if err != nil || n < 1 {
		return -1
	}
	return n
}

// lcRowOf 取「带 warn 回执」响应里的行：warn 存在时行挂在 row 键下，否则 data 本身就是行。
// 口径同后端 withWarn（干系人缺联系方式 / 工时窗口外日期）。
func lcRowOf(data map[string]any) map[string]any {
	if row, ok := data["row"].(map[string]any); ok {
		return row
	}
	return data
}

// lcSnapshotOf 解析复盘的 data_snapshot（JSON 文本列）；空或解析失败返回 nil。
func lcSnapshotOf(text string) map[string]any {
	if strings.TrimSpace(text) == "" {
		return nil
	}
	var snap map[string]any
	if err := json.Unmarshal([]byte(text), &snap); err != nil {
		return nil
	}
	return snap
}

// lcSmokeCaseID 追溯挂接目标：优先复用库里已有用例（不动它）；库里还没有用例
// （如 --only infra,platform 单跑）才自建一条，返回 (caseID, 是否本函数新建)——
// 新建的由调用方清场删除。
func lcSmokeCaseID(c *Checks, F string) (int64, bool) {
	rows := c.expectList("GET /cases（找追溯挂接目标）", c.get(F+"/cases"), 0)
	if len(rows) > 0 {
		return numberValue(firstOrNil(rows)["id"]), false
	}
	created := c.postAcceptAny("POST /cases（自建追溯挂接目标）", F+"/cases",
		map[string]any{"name": "冒烟-LC03挂接用例", "module": "冒烟"}, 0, 1005)
	return numberValue(created["id"]), true
}

// ---------- LC-01 立项单与合同里程碑 ----------

func runLifecycleCharterChecks(c *Checks) {
	report.Header("LC-01 立项单与合同里程碑")
	F := c.workspaceF()

	created := c.postExpect("POST /charters（新建立项单）", F+"/charters", map[string]any{
		"title": lcCharterTitle, "customer": "冒烟客户", "contractNo": "HT-冒烟-001",
		"startDate": "2026-11-01", "endDate": "2026-12-31", "goalText": "冒烟：立项单主链路",
	}, 0)
	charterID := numberValue(created["id"])
	c.truthy("立项单创建即草稿（id>0 且 status=DRAFT）",
		charterID > 0 && stringValue(created["status"]) == "DRAFT",
		fmt.Sprintf("id=%d status=%v", charterID, created["status"]))
	if charterID <= 0 {
		return
	}

	detail := c.getExpect("GET /charters/{id}（详情）", fmt.Sprintf("%s/charters/%d", F, charterID), 0)
	_, hasMilestones := detail["milestones"].([]any)
	c.truthy("详情回读标题并带里程碑时间轴（初始空）",
		stringValue(detail["title"]) == lcCharterTitle && hasMilestones,
		fmt.Sprintf("title=%v milestones=%v", detail["title"], detail["milestones"]))

	inList := false
	for _, row := range c.expectList("GET /charters（列表）", c.get(F+"/charters"), 0) {
		if numberValue(row["id"]) == charterID {
			inList = true
		}
	}
	c.truthy("立项单列表含新单", inList, fmt.Sprintf("charterId=%d", charterID))

	activated := c.postExpect("POST /charters/{id}/activate（提交立项）",
		fmt.Sprintf("%s/charters/%d/activate", F, charterID), map[string]any{}, 0)
	c.truthy("提交立项后状态 DRAFT→ACTIVE", stringValue(activated["status"]) == "ACTIVE",
		fmt.Sprintf("status=%v", activated["status"]))

	// 状态机守卫：仅 DRAFT 可激活（charter.activate 的 where status='DRAFT'）
	c.postExpect("POST /charters/{id}/activate（重复激活→1001）",
		fmt.Sprintf("%s/charters/%d/activate", F, charterID), map[string]any{}, 1001)

	// 里程碑整组同步（前端行内编辑后整组提交，覆盖式落库）
	// 已知后端问题：当前必 500（见文件头注），此项如实失败、修复后自愈。
	synced := c.putExpect("PUT /charters/{id}/milestones（里程碑整组同步）",
		fmt.Sprintf("%s/charters/%d/milestones", F, charterID), map[string]any{
			"milestones": []any{
				map[string]any{"name": "冒烟里程碑-需求评审", "dueDate": "2026-11-30", "status": "PENDING", "note": "冒烟"},
				map[string]any{"name": "冒烟里程碑-上线", "dueDate": "2026-12-31", "status": "MET", "note": "冒烟"},
			}}, 0)
	if ms := listOfHttp(synced); len(ms) > 0 {
		c.truthy("里程碑同步落库（2 条、按提交顺序）",
			len(ms) == 2 && stringValue(firstOrNil(ms)["name"]) == "冒烟里程碑-需求评审",
			fmt.Sprintf("共 %d 条：%v", len(ms), ms))
	}

	c.delExpect("DELETE /charters/{id}（清场，级联清里程碑）",
		fmt.Sprintf("%s/charters/%d", F, charterID), 0)
	stillThere := false
	for _, row := range c.expectList("GET /charters（清场核验）", c.get(F+"/charters"), 0) {
		if numberValue(row["id"]) == charterID {
			stillThere = true
		}
	}
	c.truthy("立项单删除后列表不再含", !stillThere, fmt.Sprintf("charterId=%d", charterID))
}

// ---------- LC-02 干系人登记 ----------

func runLifecycleStakeholderChecks(c *Checks) {
	report.Header("LC-02 干系人登记")
	F := c.workspaceF()

	// 干系人挂在 charter 下：先建承载单（有删除路由，收尾删掉级联清场）
	created := c.postExpect("POST /charters（干系人承载单）", F+"/charters", map[string]any{
		"title": lcCharterTitleSt, "customer": "冒烟客户",
	}, 0)
	charterID := numberValue(created["id"])
	if charterID <= 0 {
		return
	}
	base := fmt.Sprintf("%s/charters/%d/stakeholders", F, charterID)

	decider := c.postExpect("POST /charters/{id}/stakeholders（决策人+联系方式）", base, map[string]any{
		"name": "冒烟干系人-决策", "role": "DECIDER", "org": "冒烟客户方",
		"contact": "13800000000", "concern": "验收口径", "influence": "MID",
	}, 0)
	sid1 := numberValue(decider["id"])
	c.truthy("干系人可挂（回执不带 warn）", sid1 > 0 && stringValue(decider["warn"]) == "",
		fmt.Sprintf("id=%d %v", sid1, decider))

	rows := c.expectList("GET /charters/{id}/stakeholders（列表）", c.get(base), 0)
	c.truthy("干系人列表含登记项",
		findById(rows, sid1)["name"] == "冒烟干系人-决策",
		fmt.Sprintf("共 %d 条", len(rows)))

	updated := c.putExpect("PUT /charters/{id}/stakeholders/{sid}（改角色/影响度）",
		base+"/"+fmt.Sprint(sid1), map[string]any{
			"name": "冒烟干系人-决策", "role": "CONTACT", "org": "冒烟客户方",
			"contact": "13800000000", "concern": "验收口径", "influence": "LOW",
		}, 0)
	c.truthy("干系人可改（角色 DECIDER→CONTACT）", stringValue(updated["role"]) == "CONTACT",
		fmt.Sprintf("role=%v", updated["role"]))

	// 设计册 §三边界：高影响决策人缺联系方式 → 保存不拒绝但带 warn 回执（前端警示依据）
	warned := c.postExpect("POST /charters/{id}/stakeholders（HIGH 决策人缺联系方式）", base, map[string]any{
		"name": "冒烟干系人-缺联系方式", "role": "DECIDER", "influence": "HIGH",
	}, 0)
	sid2 := numberValue(lcRowOf(warned)["id"])
	c.truthy("高影响决策人缺联系方式→warn 回执（保存不拒绝）",
		sid2 > 0 && strings.Contains(stringValue(warned["warn"]), "联系方式"),
		fmt.Sprintf("warn=%v", warned["warn"]))

	c.delExpect("DELETE /charters/{id}/stakeholders/{sid}（清场1）", base+"/"+fmt.Sprint(sid1), 0)
	c.delExpect("DELETE /charters/{id}/stakeholders/{sid}（清场2）", base+"/"+fmt.Sprint(sid2), 0)
	after := c.expectList("GET /charters/{id}/stakeholders（清场核验）", c.get(base), 0)
	c.truthy("干系人清场后列表为空", len(after) == 0, fmt.Sprintf("剩 %d 条", len(after)))

	c.delExpect("DELETE /charters/{id}（清场承载单）", fmt.Sprintf("%s/charters/%d", F, charterID), 0)
}

// ---------- LC-03 需求与 RTM ----------

func runLifecycleRequirementChecks(c *Checks) {
	report.Header("LC-03 需求与 RTM")
	F := c.workspaceF()

	req := c.postExpect("POST /requirements（新建 P0 需求）", F+"/requirements", map[string]any{
		"title": "冒烟需求-LC03", "priority": "P0", "description": "冒烟：需求登记主链路",
	}, 0)
	reqID := numberValue(req["id"])
	code := stringValue(req["code"])
	c.truthy("需求自动编号 REQ-n（计数口径 n≥1）且出生 DRAFT",
		reqID > 0 && lcCodeSeq(code, "REQ-") >= 1 && stringValue(req["status"]) == "DRAFT",
		fmt.Sprintf("id=%d code=%v status=%v", reqID, req["code"], req["status"]))
	if reqID <= 0 {
		return
	}
	reqPath := fmt.Sprintf("%s/requirements/%d", F, reqID)

	detail := c.getExpect("GET /requirements/{id}（详情）", reqPath, 0)
	_, hasReviews := detail["reviews"].([]any)
	_, hasLinks := detail["links"].([]any)
	c.truthy("需求详情带 reviews/links（初始空时间线）", hasReviews && hasLinks,
		fmt.Sprintf("reviews=%v links=%v", detail["reviews"], detail["links"]))

	caseID, caseCreated := lcSmokeCaseID(c, F)

	reviews := c.postExpect("POST /requirements/{id}/reviews（评审登记 PASS）", reqPath+"/reviews",
		map[string]any{"conclusion": "PASS", "participants": "冒烟评审组", "note": "冒烟：需求评审"}, 0)
	reviewRows := listOfHttp(reviews)
	c.truthy("评审登记落库（时间线 1 条 PASS）",
		len(reviewRows) == 1 && stringValue(firstOrNil(reviewRows)["conclusion"]) == "PASS",
		fmt.Sprintf("共 %d 条", len(reviewRows)))

	after := c.getExpect("GET /requirements/{id}（评审后）", reqPath, 0)
	c.truthy("首条评审把 DRAFT 推到 REVIEWED", stringValue(after["status"]) == "REVIEWED",
		fmt.Sprintf("status=%v", after["status"]))

	links := c.postExpect("POST /requirements/{id}/links（挂用例 CASE）", reqPath+"/links",
		map[string]any{"targetType": "CASE", "targetId": caseID}, 0)
	linkRows := listOfHttp(links)
	c.truthy("追溯链登记成功（links 1 条 CASE）",
		len(linkRows) == 1 && stringValue(firstOrNil(linkRows)["targetType"]) == "CASE",
		fmt.Sprintf("共 %d 条", len(linkRows)))

	rtm := c.expectList("GET /rtm（追溯矩阵）", c.get(F+"/rtm"), 0)
	rtmRow := findWhere(rtm, func(row map[string]any) bool { return stringValue(row["code"]) == code })
	c.truthy("RTM 矩阵含该需求行（用例/评审计数≥1）",
		rtmRow != nil && numberValue(rtmRow["caseCount"]) >= 1 && numberValue(rtmRow["reviewCount"]) >= 1,
		fmt.Sprintf("rows=%d hit=%v", len(rtm), rtmRow))

	csvResp := c.get(F + "/rtm/export")
	c.truthy("RTM CSV 导出（HTTP 200 且含需求编号）",
		csvResp.StatusCode == 200 && strings.Contains(csvResp.RawBody, code),
		fmt.Sprintf("HTTP %d len=%d", csvResp.StatusCode, len(csvResp.RawBody)))

	c.delExpect("DELETE /requirements/{id}（清场）", reqPath, 0)
	left := c.expectList("GET /requirements（清场核验）", c.get(F+"/requirements"), 0)
	c.truthy("需求删除后列表不再含",
		findWhere(left, func(row map[string]any) bool { return numberValue(row["id"]) == reqID }) == nil,
		fmt.Sprintf("剩 %d 条", len(left)))

	if caseCreated && caseID > 0 {
		c.delExpect("DELETE /cases/{id}（清场自建挂接用例）", fmt.Sprintf("%s/cases/%d", F, caseID), 0)
	}
}

// ---------- LC-04 设计评审与基线 ----------

func runLifecycleReviewBaselineChecks(c *Checks) {
	report.Header("LC-04 设计评审与基线")
	F := c.workspaceF()

	review := c.postExpect("POST /reviews（登记 PASS+意见 2 条）", F+"/reviews", map[string]any{
		"targetType": "DESIGN", "targetRef": lcReviewRef, "conclusion": "PASS",
		"participants": "冒烟评审组",
		"opinions":     []any{"冒烟意见一：接口幂等语义需补充", "冒烟意见二：回滚预案待细化"},
	}, 0)
	reviewID := numberValue(review["id"])
	opinions, _ := review["opinions"].([]any)
	c.truthy("评审登记成功且意见落库（2 条）",
		reviewID > 0 && len(opinions) == 2,
		fmt.Sprintf("id=%d opinions=%d", reviewID, len(opinions)))
	if reviewID <= 0 {
		return
	}

	listed := c.expectList("GET /reviews（列表）", c.get(F+"/reviews"), 0)
	row := findById(listed, reviewID)
	c.truthy("评审列表含登记项（opinionCount=2）",
		stringValue(row["targetRef"]) == lcReviewRef && numberValue(row["opinionCount"]) == 2,
		fmt.Sprintf("%v", row))

	// 设计册 §三边界：驳回必须附至少一条意见——没意见的驳回等于「不许过又不说为什么」
	c.postExpect("POST /reviews（REJECT 无意见→1001）", F+"/reviews", map[string]any{
		"targetType": "DESIGN", "targetRef": lcReviewRef, "conclusion": "REJECT",
	}, 1001)

	baselined := c.postExpect("POST /baselines（设基线 B1）", F+"/baselines", map[string]any{
		"targetType": "DESIGN", "targetRef": lcReviewRef, "baselineTag": "B1",
		"snapshotRef": "smoke-snapshot-1",
	}, 0)
	c.truthy("基线设置成功（该对象清单 1 条）", len(listOfHttp(baselined)) == 1,
		fmt.Sprintf("%v", baselined))

	// 设计册 §六：同一（对象，tag）重复设基线幂等（多基线并存，历史保留）
	again := c.postExpect("POST /baselines（同 tag 重复→幂等）", F+"/baselines", map[string]any{
		"targetType": "DESIGN", "targetRef": lcReviewRef, "baselineTag": "B1",
		"snapshotRef": "smoke-snapshot-1",
	}, 0)
	c.truthy("同（对象，tag）重复设基线幂等（仍 1 条）", len(listOfHttp(again)) == 1,
		fmt.Sprintf("%v", again))

	queried := c.expectList("GET /baselines?targetType&targetRef（查询）",
		c.get(F+"/baselines?targetType=DESIGN&targetRef="+lcReviewRef), 0)
	c.truthy("基线查询回显（tag=B1）",
		len(queried) == 1 && stringValue(firstOrNil(queried)["baselineTag"]) == "B1",
		fmt.Sprintf("共 %d 条", len(queried)))

	c.delExpect("DELETE /reviews/{id}（清场，意见级联删）", fmt.Sprintf("%s/reviews/%d", F, reviewID), 0)
	after := c.expectList("GET /reviews（清场核验）", c.get(F+"/reviews"), 0)
	c.truthy("评审删除后列表不再含",
		findWhere(after, func(r map[string]any) bool { return numberValue(r["id"]) == reviewID }) == nil,
		fmt.Sprintf("剩 %d 条", len(after)))
}

// ---------- LC-05 工时与迭代 ----------

func runLifecycleSprintChecks(c *Checks) {
	report.Header("LC-05 工时与迭代")
	F := c.workspaceF()

	// 迭代无删除路由（设计册：迭代只闭合不删除）→ 按名复用，避免复跑堆积
	sprintID := int64(0)
	for _, row := range c.expectList("GET /sprints（找冒烟迭代）", c.get(F+"/sprints"), 0) {
		if stringValue(row["name"]) == lcSprintName {
			sprintID = numberValue(row["id"])
		}
	}
	if sprintID > 0 {
		c.ok("迭代按名复用（无删除路由，幂等登记）")
	} else {
		sprint := c.postExpect("POST /sprints（新建迭代）", F+"/sprints", map[string]any{
			"name": lcSprintName, "startDate": lcSprintStart, "endDate": lcSprintEnd,
			"goalText": "冒烟：工时登记主链路",
		}, 0)
		sprintID = numberValue(sprint["id"])
		c.truthy("迭代新建默认 PLANNED", sprintID > 0 && stringValue(sprint["status"]) == "PLANNED",
			fmt.Sprintf("id=%d status=%v", sprintID, sprint["status"]))
	}
	if sprintID <= 0 {
		return
	}
	sprintPath := fmt.Sprintf("%s/sprints/%d", F, sprintID)

	c.putExpect("PUT /sprints/{id}（置 ACTIVE+窗口）", sprintPath, map[string]any{
		"status": "ACTIVE", "startDate": lcSprintStart, "endDate": lcSprintEnd,
		"goalText": "冒烟：工时登记主链路",
	}, 0)

	// 先清上一轮可能残留的工时（上轮中断场景），保证 progress 断言确定性
	for _, t := range c.expectList("GET /sprints/{id}/timesheets（清点残留）",
		c.get(sprintPath+"/timesheets"), 0) {
		c.delExpect("DELETE /sprints/{id}/timesheets/{tid}（清残留）",
			fmt.Sprintf("%s/timesheets/%d", sprintPath, numberValue(t["id"])), 0)
	}

	sheet := c.postExpect("POST /sprints/{id}/timesheets（窗口内 6.5h）", sprintPath+"/timesheets",
		map[string]any{"member": "冒烟工程师", "workDate": "2026-11-25", "hours": 6.5, "note": "冒烟工时"}, 0)
	sheetID := numberValue(lcRowOf(sheet)["id"])
	c.truthy("窗口内工时登记成功且无 warn",
		sheetID > 0 && stringValue(sheet["warn"]) == "",
		fmt.Sprintf("id=%d warn=%v", sheetID, sheet["warn"]))

	// 设计册 §三边界：日期超出迭代窗口 → 照常登记但带 warn 回执（前端警示依据）
	outside := c.postExpect("POST /sprints/{id}/timesheets（窗口外日期）", sprintPath+"/timesheets",
		map[string]any{"member": "冒烟工程师", "workDate": "2026-12-20", "hours": 1.0}, 0)
	outID := numberValue(lcRowOf(outside)["id"])
	c.truthy("窗口外工时照常登记但带 warn 回执",
		outID > 0 && strings.Contains(stringValue(outside["warn"]), "迭代窗口"),
		fmt.Sprintf("warn=%v", outside["warn"]))
	if outID > 0 {
		c.delExpect("DELETE /sprints/{id}/timesheets/{tid}（清窗口外那条）",
			fmt.Sprintf("%s/timesheets/%d", sprintPath, outID), 0)
	}

	progress := c.getExpect("GET /sprints/{id}/progress（工时汇总）", sprintPath+"/progress", 0)
	c.truthy("进度聚合数值正确（hours=6.5 entries=1 members=1）",
		math.Abs(numberValueFloat(progress["timesheetHours"])-6.5) < 0.001 &&
			numberValue(progress["entries"]) == 1 && numberValue(progress["members"]) == 1,
		fmt.Sprintf("%v", progress))

	if sheetID > 0 {
		c.delExpect("DELETE /sprints/{id}/timesheets/{tid}（撤销 6.5h 登记）",
			fmt.Sprintf("%s/timesheets/%d", sprintPath, sheetID), 0)
	}
	zero := c.getExpect("GET /sprints/{id}/progress（撤销后）", sprintPath+"/progress", 0)
	c.truthy("撤销后工时汇总归零", math.Abs(numberValueFloat(zero["timesheetHours"])) < 0.001,
		fmt.Sprintf("%v", zero))

	// 无删除路由：收尾置 CLOSED 闭合迭代（下一轮按名复用时会先复位 ACTIVE）
	c.putExpect("PUT /sprints/{id}（收尾置 CLOSED）", sprintPath, map[string]any{"status": "CLOSED"}, 0)
}

// ---------- LC-06 风险与变更 ----------

func runLifecycleRiskChangeChecks(c *Checks) {
	report.Header("LC-06 风险与变更")
	F := c.workspaceF()

	// 风险无删除路由（登记册语义：闭环留痕）→ 按描述复用
	riskID := int64(0)
	for _, row := range c.expectList("GET /risks（找冒烟风险）", c.get(F+"/risks"), 0) {
		if stringValue(row["description"]) == lcRiskDesc {
			riskID = numberValue(row["id"])
		}
	}
	if riskID > 0 {
		c.ok("风险按描述复用（登记册不删，幂等流转）")
	} else {
		risk := c.postExpect("POST /risks（登记 HIGH 风险）", F+"/risks", map[string]any{
			"description": lcRiskDesc, "level": "HIGH", "mitigation": "冒烟：限流预案",
		}, 0)
		riskID = numberValue(risk["id"])
		c.truthy("风险登记即 OPEN", riskID > 0 && stringValue(risk["status"]) == "OPEN",
			fmt.Sprintf("id=%d status=%v", riskID, risk["status"]))
	}
	if riskID <= 0 {
		return
	}
	riskPath := fmt.Sprintf("%s/risks/%d", F, riskID)

	// 复位：OPEN + 清 closeNote（上一轮可能已闭环）——保证 1001 断言确定性
	c.putExpect("PUT /risks/{id}（复位 OPEN+清 closeNote）", riskPath, map[string]any{
		"status": "OPEN", "level": "HIGH", "closeNote": "", "mitigation": "冒烟：限流预案",
	}, 0)
	c.putExpect("PUT /risks/{id}（流转 TRACKING）", riskPath, map[string]any{"status": "TRACKING"}, 0)
	// 设计册 §三边界：CLOSED 必须有关闭说明——风险闭环要有审计锚点，缺失拒绝
	c.putExpect("PUT /risks/{id}（CLOSED 无 closeNote→1001）", riskPath, map[string]any{"status": "CLOSED"}, 1001)
	closed := c.putExpect("PUT /risks/{id}（CLOSED 带 closeNote）", riskPath, map[string]any{
		"status": "CLOSED", "closeNote": "冒烟：限流已上线，风险消除",
	}, 0)
	c.truthy("风险闭环成功（CLOSED）", stringValue(closed["status"]) == "CLOSED",
		fmt.Sprintf("status=%v", closed["status"]))

	change := c.postExpect("POST /changes（提变更）", F+"/changes", map[string]any{
		"content": "冒烟：调整限流阈值 1000→2000", "impactText": "冒烟：压测场景影响评估",
	}, 0)
	changeID := numberValue(change["id"])
	c.truthy("变更自动编号 CHG-n（n≥1）且出生 PENDING",
		changeID > 0 && lcCodeSeq(stringValue(change["code"]), "CHG-") >= 1 &&
			stringValue(change["conclusion"]) == "PENDING",
		fmt.Sprintf("id=%d code=%v conclusion=%v", changeID, change["code"], change["conclusion"]))
	if changeID <= 0 {
		return
	}
	changePath := fmt.Sprintf("%s/changes/%d", F, changeID)
	approved := c.putExpect("PUT /changes/{id}（批准）", changePath,
		map[string]any{"conclusion": "APPROVED", "reviewer": "admin"}, 0)
	c.truthy("变更批准后 APPROVED", stringValue(approved["conclusion"]) == "APPROVED",
		fmt.Sprintf("conclusion=%v", approved["conclusion"]))
	// 设计册 §六边界：已评审不可再改（拒绝后不可复活，批准后不可翻案；SQL 层 PENDING 守卫兜底）
	c.putExpect("PUT /changes/{id}（已评审再改→1001）", changePath,
		map[string]any{"conclusion": "REJECTED", "reviewer": "admin"}, 1001)
}

// ---------- LC-07 发布与检查单 ----------

func runLifecycleReleaseChecks(c *Checks) {
	report.Header("LC-07 发布与检查单")
	F := c.workspaceF()

	// 发布无删除路由（发布史留痕）→ 版本固定、每轮新建一张走完整状态机
	// （标准全量链路项目每轮重建，不跨轮累积；--keep 复跑每轮 +1 条，登记史语义可接受）
	release := c.postExpect("POST /releases（新建发布）", F+"/releases", map[string]any{
		"version": lcReleaseVersion, "windowStart": "2026-11-23 01:00", "windowEnd": "2026-11-23 03:00",
		"scopeText": "冒烟：发布主链路", "rollbackPlan": "冒烟：回滚到上一版本", "executor": "admin",
	}, 0)
	releaseID := numberValue(release["id"])
	c.truthy("发布出生一律 PLANNED（status 不收参）",
		releaseID > 0 && stringValue(release["status"]) == "PLANNED",
		fmt.Sprintf("id=%d status=%v", releaseID, release["status"]))
	if releaseID <= 0 {
		return
	}
	releasePath := fmt.Sprintf("%s/releases/%d", F, releaseID)

	// 设计册 §六：finalize 只认 EXECUTING
	c.postExpect("POST /releases/{id}/finalize（PLANNED 直接收口→1001）",
		releasePath+"/finalize", map[string]any{}, 1001)
	c.putExpect("PUT /releases/{id}（PLANNED→EXECUTING）", releasePath,
		map[string]any{"status": "EXECUTING"}, 0)

	checks := c.postExpect("POST /releases/{id}/checks（落三组检查单）", releasePath+"/checks", map[string]any{
		"checks": []any{
			map[string]any{"group": "PRE", "itemText": "冒烟：备份与回滚预案确认"},
			map[string]any{"group": "DURING", "itemText": "冒烟：服务健康检查"},
			map[string]any{"group": "POST", "itemText": "冒烟：核心链路回归"},
		}}, 0)
	checkRows := listOfHttp(checks)
	c.truthy("检查单批量落库（3 项、PRE→DURING→POST 序）",
		len(checkRows) == 3 && stringValue(firstOrNil(checkRows)["grp"]) == "PRE",
		fmt.Sprintf("共 %d 条：%v", len(checkRows), checkRows))
	if len(checkRows) != 3 {
		return
	}

	// 设计册 §三边界：❎（result=2）必填备注——「没跑过还说上线没问题」的留痕缺失不放行
	c.putExpect("PUT /releases/checks/{cid}（❎ 无备注→1001）",
		fmt.Sprintf("%s/releases/checks/%d", F, numberValue(checkRows[0]["id"])),
		map[string]any{"result": 2}, 1001)
	// 设计册 §六：finalize 拦截未过项（此时 3 项都还是未勾 result=0）
	c.postExpect("POST /releases/{id}/finalize（存在未过项→1001）",
		releasePath+"/finalize", map[string]any{}, 1001)

	for i, row := range checkRows {
		c.putExpect(fmt.Sprintf("PUT /releases/checks/{cid}（勾选✅ %d/3）", i+1),
			fmt.Sprintf("%s/releases/checks/%d", F, numberValue(row["id"])),
			map[string]any{"result": 1, "note": ""}, 0)
	}

	finalized := c.postExpect("POST /releases/{id}/finalize（检查全过收口）",
		releasePath+"/finalize", map[string]any{}, 0)
	finalAny, _ := finalized["checks"].([]any)
	finalRows := toRows(finalAny)
	allOne := len(finalRows) == 3
	for _, r := range finalRows {
		if numberValue(r["result"]) != 1 || stringValue(r["doneBy"]) == "" {
			allOne = false
		}
	}
	c.truthy("finalize 后 SUCCESS 且勾选留痕（doneBy 非空）",
		stringValue(finalized["status"]) == "SUCCESS" && allOne,
		fmt.Sprintf("status=%v checks=%d", finalized["status"], len(finalRows)))

	listed := c.expectList("GET /releases（列表）", c.get(F+"/releases"), 0)
	row := findById(listed, releaseID)
	c.truthy("发布列表汇总（checkTotal=3 checkPassed=3）",
		numberValue(row["checkTotal"]) == 3 && numberValue(row["checkPassed"]) == 3,
		fmt.Sprintf("%v", row))

	// 回滚链（FP-07 验收口径：回滚状态 + 复盘提示回执）
	rb := c.postExpect("POST /releases（回滚演练单）", F+"/releases", map[string]any{
		"version": lcReleaseVersion + "-rb", "executor": "admin",
	}, 0)
	rbID := numberValue(rb["id"])
	if rbID > 0 {
		c.putExpect("PUT /releases/{id}（回滚演练 EXECUTING）",
			fmt.Sprintf("%s/releases/%d", F, rbID), map[string]any{"status": "EXECUTING"}, 0)
		rolled := c.putExpect("PUT /releases/{id}（EXECUTING→ROLLED_BACK）",
			fmt.Sprintf("%s/releases/%d", F, rbID), map[string]any{"status": "ROLLED_BACK"}, 0)
		c.truthy("回滚落定并提示挂复盘（rollbackHint）",
			stringValue(rolled["status"]) == "ROLLED_BACK" &&
				strings.Contains(stringValue(rolled["rollbackHint"]), "复盘"),
			fmt.Sprintf("%v", rolled))
	}
}

// ---------- LC-08 值班与事件 ----------

func runLifecycleDutyEventChecks(c *Checks) {
	report.Header("LC-08 值班与事件")
	F := c.workspaceF()

	duty := c.postExpect("POST /duties（排班登记）", F+"/duties", map[string]any{
		"member": "冒烟值班员", "contact": "13900000000",
		"startDate": "2026-11-23", "endDate": "2026-11-30",
	}, 0)
	dutyID := numberValue(duty["id"])
	c.truthy("值班排班可登记（回 id）", dutyID > 0, fmt.Sprintf("%v", duty))

	inDuty := false
	for _, row := range c.expectList("GET /duties（列表）", c.get(F+"/duties"), 0) {
		if stringValue(row["member"]) == "冒烟值班员" {
			inDuty = true
		}
	}
	c.truthy("值班列表含登记项", inDuty, fmt.Sprintf("dutyId=%d", dutyID))

	event := c.postExpect("POST /events（P1 事件登记）", F+"/events", map[string]any{
		"title": "冒烟：支付回调超时", "level": "P1",
		"dutyMember": "冒烟值班员", "alertRef": "ALERT-smoke-1",
	}, 0)
	eventID := numberValue(event["id"])
	c.truthy("事件自动编号 EVT-n（n≥1）且出生 FOUND",
		eventID > 0 && lcCodeSeq(stringValue(event["code"]), "EVT-") >= 1 &&
			stringValue(event["status"]) == "FOUND",
		fmt.Sprintf("id=%d code=%v status=%v", eventID, event["code"], event["status"]))
	if eventID <= 0 {
		return
	}
	eventPath := fmt.Sprintf("%s/events/%d", F, eventID)

	responded := c.postExpect("POST /events/{id}/transition（响应）",
		eventPath+"/transition", map[string]any{"action": "RESPOND"}, 0)
	c.truthy("响应后 RESPONDING 且回响应时长（respondMinutes）",
		stringValue(responded["status"]) == "RESPONDING" && responded["respondMinutes"] != nil,
		fmt.Sprintf("status=%v respondMinutes=%v", responded["status"], responded["respondMinutes"]))

	// 设计册 §三边界：解决必填根因摘要——缺失直接拒，不带状态走
	c.postExpect("POST /events/{id}/transition（解决缺根因→1001）",
		eventPath+"/transition", map[string]any{"action": "RESOLVE"}, 1001)
	resolved := c.postExpect("POST /events/{id}/transition（解决带根因）",
		eventPath+"/transition", map[string]any{"action": "RESOLVE", "rootCause": "冒烟：下游超时阈值过低"}, 0)
	c.truthy("解决后 RESOLVED", stringValue(resolved["status"]) == "RESOLVED",
		fmt.Sprintf("status=%v", resolved["status"]))
	reviewed := c.postExpect("POST /events/{id}/transition（复盘）",
		eventPath+"/transition", map[string]any{"action": "REVIEW"}, 0)
	c.truthy("复盘后 REVIEWED", stringValue(reviewed["status"]) == "REVIEWED",
		fmt.Sprintf("status=%v", reviewed["status"]))

	detail := c.getExpect("GET /events/{id}（详情回读）", eventPath, 0)
	c.truthy("事件详情留痕（rootCause/respondMinutes）",
		stringValue(detail["rootCause"]) != "" && detail["respondMinutes"] != nil,
		fmt.Sprintf("rootCause=%v", detail["rootCause"]))
}

// ---------- LC-09 验收单流程 ----------

func runLifecycleAcceptanceChecks(c *Checks) {
	report.Header("LC-09 验收单流程")
	F := c.workspaceF()

	acc := c.postExpect("POST /acceptances（带 2 验收项：1✅1❌）", F+"/acceptances", map[string]any{
		"title": "冒烟验收单-LC09", "basisRef": "冒烟合同-001",
		"items": []any{
			map[string]any{"deliverable": "冒烟：登录链路", "result": "PASS"},
			map[string]any{"deliverable": "冒烟：退款链路", "result": "FAIL", "note": "冒烟：超时不返回"},
		},
	}, 0)
	accID := numberValue(acc["id"])
	accItemsAny, _ := acc["items"].([]any)
	itemRows := toRows(accItemsAny)
	c.truthy("验收单出生 PENDING 且项落库（2 项）",
		accID > 0 && stringValue(acc["conclusion"]) == "PENDING" && len(itemRows) == 2,
		fmt.Sprintf("id=%d conclusion=%v items=%d", accID, acc["conclusion"], len(itemRows)))
	if accID <= 0 {
		return
	}
	c.truthy("passRate 半数（1/2=0.5）", math.Abs(numberValueFloat(acc["passRate"])-0.5) < 0.001,
		fmt.Sprintf("passRate=%v", acc["passRate"]))

	accPath := fmt.Sprintf("%s/acceptances/%d", F, accID)
	// 设计册 §三边界：有 ❌ 项时结论必未通过——「有未过项还说验收通过」的验收单不放行
	c.putExpect("PUT /acceptances/{id}（有 ❌ 结论 PASSED→1001）", accPath,
		map[string]any{"conclusion": "PASSED"}, 1001)

	failItem := findWhere(itemRows, func(row map[string]any) bool { return stringValue(row["result"]) == "FAIL" })
	c.truthy("找到 ❌ 验收项（整改目标）", failItem != nil, fmt.Sprintf("items=%v", itemRows))
	if failItem == nil {
		return
	}
	// ❌ 项「转缺陷」：本阶段只透传 defectRef 留痕（登记由缺陷域承载）
	fixed := c.putExpect("PUT /acceptances/items/{iid}（❌ 整改转✅+defectRef）",
		fmt.Sprintf("%s/acceptances/items/%d", F, numberValue(failItem["id"])),
		map[string]any{"result": "PASS", "note": "冒烟：已修复复验", "defectRef": "冒烟-转缺陷-001"}, 0)
	c.truthy("验收项整改后 PASS 且缺陷引用留痕",
		stringValue(fixed["result"]) == "PASS" && stringValue(fixed["defectRef"]) != "",
		fmt.Sprintf("%v", fixed))

	passed := c.putExpect("PUT /acceptances/{id}（结论 PASSED）", accPath,
		map[string]any{"conclusion": "PASSED", "customerSigner": "冒烟客户代表"}, 0)
	c.truthy("整改后结论 PASSED", stringValue(passed["conclusion"]) == "PASSED",
		fmt.Sprintf("conclusion=%v", passed["conclusion"]))
	c.truthy("全过后 passRate=1", math.Abs(numberValueFloat(passed["passRate"])-1) < 0.001,
		fmt.Sprintf("passRate=%v", passed["passRate"]))

	listed := c.expectList("GET /acceptances（列表）", c.get(F+"/acceptances"), 0)
	row := findById(listed, accID)
	c.truthy("验收单列表汇总（itemTotal=2 itemPassed=2）",
		numberValue(row["itemTotal"]) == 2 && numberValue(row["itemPassed"]) == 2,
		fmt.Sprintf("%v", row))
}

// ---------- LC-10 复盘报告 ----------

func runLifecycleRetroChecks(c *Checks) {
	report.Header("LC-10 复盘报告")
	F := c.workspaceF()

	// 复盘无删除路由（时点结论留痕）→ 按标题复用；条目用 PUT 整组覆盖保证幂等
	retroID := int64(0)
	for _, row := range c.expectList("GET /retros（找冒烟复盘）", c.get(F+"/retros"), 0) {
		if stringValue(row["title"]) == lcRetroTitle {
			retroID = numberValue(row["id"])
		}
	}
	if retroID > 0 {
		c.ok("复盘按标题复用（时点留痕不删，幂等登记）")
	} else {
		retro := c.postExpect("POST /retros（新建复盘）", F+"/retros", map[string]any{
			"title": lcRetroTitle, "heldDate": "2026-11-23",
		}, 0)
		retroID = numberValue(retro["id"])
		c.truthy("复盘新建成功", retroID > 0, fmt.Sprintf("id=%d", retroID))
	}
	if retroID <= 0 {
		return
	}
	retroPath := fmt.Sprintf("%s/retros/%d", F, retroID)

	detail := c.getExpect("GET /retros/{id}（详情）", retroPath, 0)
	snap := lcSnapshotOf(stringValue(detail["dataSnapshot"]))
	defectIsNum := false
	if snap != nil {
		_, defectIsNum = snap["defectTotal"].(float64)
	}
	c.truthy("登记时点聚合快照（dataSnapshot.defectTotal 为数值字段）",
		snap != nil && defectIsNum, fmt.Sprintf("snapshot=%v", detail["dataSnapshot"]))

	// 设计册 §四：行动项带责任人与期限——ACTION 缺 owner 直接拒
	c.postExpect("POST /retros/{id}/items（ACTION 缺 owner→1001）", retroPath+"/items",
		map[string]any{"kind": "ACTION", "text": "冒烟：补齐回归用例"}, 1001)

	c.putExpect("PUT /retros/{id}（三栏条目整组覆盖）", retroPath, map[string]any{
		"items": []any{
			map[string]any{"kind": "GOOD", "text": "冒烟：发布检查单拦截了未过项"},
			map[string]any{"kind": "IMPROVE", "text": "冒烟：告警分级可以更细"},
			map[string]any{"kind": "ACTION", "text": "冒烟：补齐回归用例", "owner": "admin", "dueDate": "2026-11-30"},
		}}, 0)
	after := c.getExpect("GET /retros/{id}（条目回读）", retroPath, 0)
	retroItemsAny, _ := after["items"].([]any)
	retroItems := toRows(retroItemsAny)
	actionItem := findWhere(retroItems, func(row map[string]any) bool { return stringValue(row["kind"]) == "ACTION" })
	c.truthy("三栏条目落库（3 条且 ACTION 带责任人）",
		len(retroItems) == 3 && actionItem != nil && stringValue(actionItem["owner"]) == "admin",
		fmt.Sprintf("items=%d", len(retroItems)))

	// 素材挂接：CHANGE 每轮新建（refId 每轮不同）→ 先挂成功再查重，两步都确定
	refsPath := retroPath + "/refs"
	refsAny, _ := after["refs"].([]any)
	refs := toRows(refsAny)
	chgID := int64(0)
	for _, row := range c.expectList("GET /changes（找本轮变更）", c.get(F+"/changes"), 0) {
		if stringValue(row["conclusion"]) == "APPROVED" && lcCodeSeq(stringValue(row["code"]), "CHG-") >= 1 {
			chgID = numberValue(row["id"])
			break
		}
	}
	if chgID > 0 {
		added := c.postExpect("POST /retros/{id}/refs（挂变更素材）", refsPath,
			map[string]any{"refType": "CHANGE", "refId": chgID}, 0)
		c.truthy("素材挂接成功（refs 含 CHANGE）", len(listOfHttp(added)) >= 1,
			fmt.Sprintf("refs=%d", len(listOfHttp(added))))
		c.postExpect("POST /retros/{id}/refs（同素材重复→1001）", refsPath,
			map[string]any{"refType": "CHANGE", "refId": chgID}, 1001)
	}
	// RISK 素材（风险按描述复用 → 可能已挂）：未挂则挂+查重；已挂则直接验查重拒绝
	riskID := int64(0)
	for _, row := range c.expectList("GET /risks（找冒烟风险）", c.get(F+"/risks"), 0) {
		if stringValue(row["description"]) == lcRiskDesc {
			riskID = numberValue(row["id"])
			break
		}
	}
	if riskID > 0 {
		already := false
		for _, ref := range refs {
			if stringValue(ref["refType"]) == "RISK" && numberValue(ref["refId"]) == riskID {
				already = true
			}
		}
		if !already {
			c.postExpect("POST /retros/{id}/refs（挂风险素材）", refsPath,
				map[string]any{"refType": "RISK", "refId": riskID}, 0)
		}
		c.postExpect("POST /retros/{id}/refs（RISK 重复挂接→1001）", refsPath,
			map[string]any{"refType": "RISK", "refId": riskID}, 1001)
	}
}
