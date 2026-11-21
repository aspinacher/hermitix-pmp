package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// seedBuildDocs 建 5 种类型的文档（Markdown / 表格 / 思维导图 / 问卷 / 流程图），其余几篇挂成**子文档**。
// 文档树是**每一级都是文档**（单源式）：先建第一篇当父文档，其余演示多级目录。
func seedBuildDocs(c *seedClient, f string) map[string]any {
	type sample struct {
		title, kind, content string
	}
	samples := []sample{
		{"交易中台测试方案", "MARKDOWN", "# 交易中台测试方案\n\n## 目标\n- 下单链路可用\n- 支付成功率 > 99.9%\n\n## 用例\n| 场景 | 期望 |\n|------|------|\n| 正常下单 | 成功 |\n| 库存不足 | 提示 |\n"},
		{"接口覆盖矩阵", "TABLE", `{"header":["接口","用例数","通过"],"rows":[["创建订单","12","12"],["查询订单","8","7"]]}`},
		{"下单链路拆解", "MINDMAP", `{"data":{"text":"下单"},"children":[{"data":{"text":"校验"},"children":[]},{"data":{"text":"扣库存"},"children":[]},{"data":{"text":"支付"},"children":[]}]}`},
		{"回归质量问卷", "SURVEY", `{"title":"回归质量问卷","elements":[{"type":"radiogroup","name":"pass","title":"本次回归是否通过？","choices":["通过","不通过"]},{"type":"text","name":"note","title":"补充说明"}]}`},
		{"支付流程", "DRAW", "graph TD\n  A[提交订单] --> B{库存够?}\n  B -->|是| C[唤起支付]\n  B -->|否| D[提示不足]\n"},
	}
	var created []float64
	var parentID string
	for _, s := range samples {
		body := map[string]any{"title": s.title, "kind": s.kind, "content": s.content}
		if parentID != "" {
			body["parentId"] = parentID
		}
		data := c.ok(c.post(f+"/docs", body), "建文档 "+s.title)
		if data != nil {
			if id, ok := data["id"].(float64); ok {
				created = append(created, id)
				if parentID == "" {
					parentID = fmt.Sprintf("%v", id)
				}
			}
		}
	}
	return map[string]any{"文档已建": created}
}

// seedOps 运维中心演示数据：一台执行机、一个命令动作、一条编排并真跑一次。
// 模型观：机器（nodes）· 动作（actions）· 编排（pipelines）三件事——没有主机组与组件模板。
func seedOps(c *seedClient, name string) bool {
	node := c.ok(c.post("/api/v1/ops/resources/machines", map[string]any{
		"name": name + "-执行机", "spec": map[string]any{"address": "127.0.0.1", "deviceType": "执行机",
			"tags": "demo", "description": "演示用的执行机", "status": "ONLINE"}}), "建运维执行机")
	if node == nil {
		return false
	}
	action := c.ok(c.post("/api/v1/ops/resources/actiontemplates", map[string]any{
		"name": name + "-演示动作", "spec": map[string]any{"kind": "COMMAND", "category": "演示",
			"description": "只 echo 一行，用来 verify 编排链路",
			"command": "echo demo-step", "interpreter": "SHELL"}}), "建运维动作")
	if action == nil {
		return false
	}
	nodeID := fmt.Sprintf("%v", node["id"])
	actionID := fmt.Sprintf("%v", action["id"])
	pipeline := c.ok(c.post("/api/v1/ops/resources/pipelines", map[string]any{
		"name": name + "-演示编排", "spec": map[string]any{"description": "查看环境版本",
			"steps": []any{map[string]any{"seq": 1, "actionId": actionID, "nodeId": nodeID, "timeoutSec": 30}}}}), "建运维编排")
	if pipeline == nil {
		return false
	}
	pID, _ := pipeline["id"].(string)
	c.post("/api/v1/ops/pipelines/"+pID+"/run", map[string]any{})
	return true
}

// seedProject 给一个项目灌全套演示数据；返回「功能点 → 结果」。**项目已存在则整体跳过**（可重复跑）。
func seedProject(c *seedClient, slug, name, systemCode string, members []string) map[string]any {
	result := map[string]any{}
	existing := seedDataOf(c.get("/api/v1/projects"))
	var rows []any
	switch t := existing.(type) {
	case []any:
		rows = t
	case map[string]any:
		rows, _ = t["list"].([]any)
	}
	for _, row := range rows {
		if m, ok := row.(map[string]any); ok && m["slug"] == slug {
			return map[string]any{"跳过（项目已存在）": slug}
		}
	}
	c.ok(c.post("/api/v1/projects", map[string]any{
		"name": name, "slug": slug, "systemCode": systemCode, "visibility": "PUBLIC",
		"description": name + "（演示数据）"}), "建项目 "+slug)
	f := "/api/v1/projects/" + slug + "/functional"
	perf := "/api/v1/projects/" + slug + "/performance"
	sec := "/api/v1/projects/" + slug + "/security"
	auto := "/api/v1/projects/" + slug + "/automation"
	fe := "/api/v1/projects/" + slug + "/frontend"
	count := seedCount()
	otherCount := count
	if otherCount > 30 {
		otherCount = 30
	}

	for _, uid := range members {
		c.ok(c.post("/api/v1/projects/"+slug+"/members",
			map[string]any{"userId": uid, "projectRole": "CONTRIBUTOR"}), "加项目成员")
	}

	// —— 用例 / 缺陷 / 计划（功能测试）——
	modules := []string{"用户中心", "订单", "购物车", "支付", "库存", "优惠券"}
	type cp struct{ title, module string }
	casePlan := []cp{{"登录成功", "用户中心"}, {"登录失败-密码错", "用户中心"}, {"创建订单", "订单"},
		{"查询订单列表", "订单"}, {"购物车加商品", "购物车"}, {"支付回调", "支付"}}
	for i := len(casePlan); i < count; i++ {
		m := modules[i%len(modules)]
		casePlan = append(casePlan, cp{fmt.Sprintf("%s用例 %03d", m, i+1), m})
	}
	var caseIDs []string
	for _, it := range casePlan {
		data := c.ok(c.post(f+"/cases", map[string]any{
			"name": it.title, "module": it.module, "caseType": "API_TEST",
			"description": it.title + " 的步骤与期望", "tags": []string{"回归", it.module}}), "建用例 "+it.title)
		if data != nil {
			if id, ok := data["id"].(string); ok {
				caseIDs = append(caseIDs, id)
			} else if id, ok := data["id"].(float64); ok {
				caseIDs = append(caseIDs, fmt.Sprintf("%v", id))
			}
		}
	}
	result["用例"] = len(caseIDs)

	type dp struct{ title, category, severity, priority string }
	categories := []string{"功能", "性能", "界面", "兼容性", "安全", "数据"}
	severities := []string{"P0", "P1", "P2", "P3"}
	priorities := []string{"HIGH", "MEDIUM", "LOW"}
	defectPlan := []dp{{"支付回调偶发超时", "性能", "P1", "HIGH"}, {"订单列表分页错乱", "功能", "P2", "MEDIUM"},
		{"购物车金额精度丢失", "数据", "P0", "HIGH"}, {"登录页在小屏错位", "界面", "P3", "LOW"},
		{"越权查看他人订单", "安全", "P0", "HIGH"}, {"IE 下样式异常", "兼容性", "P3", "LOW"}}
	for i := len(defectPlan); i < count; i++ {
		defectPlan = append(defectPlan, dp{
			fmt.Sprintf("%s缺陷 %03d", categories[i%len(categories)], i+1),
			categories[i%len(categories)], severities[i%len(severities)], priorities[i%len(priorities)]})
	}
	var defectIDs []string
	for _, it := range defectPlan {
		data := c.ok(c.post(f+"/defects", map[string]any{
			"title": it.title, "module": "订单", "severity": it.severity, "priority": it.priority,
			"description": it.title + " 的复现步骤"}), "建缺陷 "+it.title)
		if data != nil {
			id, _ := data["id"].(string)
			if id == "" {
				id = fmt.Sprintf("%v", data["id"])
			}
			defectIDs = append(defectIDs, id)
			assignee := any(nil)
			if len(members) > 0 {
				assignee = members[len(defectIDs)%len(members)]
			}
			c.put(f+"/defects/"+id, map[string]any{
				"title": it.title, "category": it.category, "severity": it.severity, "priority": it.priority,
				"assigneeId": assignee, "description": it.title + " 的复现步骤"})
		}
	}
	// 前两条往下流转一步（让状态分布好看）
	for i, id := range defectIDs {
		if i >= 2 {
			break
		}
	options, _ := seedDataOf(c.get(f + "/defects/" + id + "/transitions")).([]any)
		if len(options) > 0 {
			if m, ok := options[0].(map[string]any); ok {
				c.post(f+"/defects/"+id+"/transition", map[string]any{
					"targetStatus": m["targetStatus"], "comment": "演示：受理"})
			}
		}
	}
	result["缺陷"] = len(defectIDs)

	for _, p := range []struct{ title, cron string }{
		{"每日冒烟回归", "0 0 2 * * ?"}, {"版本前全量回归", ""}} {
		data := c.ok(c.post(f+"/plans", map[string]any{
			"name": p.title, "description": "演示计划", "caseIds": caseIDs}), "建计划 "+p.title)
		if data != nil {
			id, _ := data["id"].(string)
			if id == "" {
				id = fmt.Sprintf("%v", data["id"])
			}
			if p.cron != "" {
				c.put(f+"/plans/"+id, map[string]any{"name": p.title, "cronExpression": p.cron})
			}
			c.post(f+"/plans/"+id+"/execute", map[string]any{"triggerType": "MANUAL"})
		}
	}
	result["测试计划"] = 2

	// —— 其它工作类型的用例 ——
	for _, kind := range []struct{ kind, path string }{
		{"scripts", auto}, {"fecases", fe}, {"seccases", sec}} {
		made := 0
		for i := 0; i < otherCount; i++ {
			title := fmt.Sprintf("%s-%s-%03d", name, kind.kind, i+1)
			if c.ok(c.post(fmt.Sprintf("%s/%s", kind.path, kind.kind), map[string]any{
				"name": title, "module": "用户中心", "description": "演示数据",
				"tags": []string{"演示"}}), "建 "+kind.kind) != nil {
				made++
			}
		}
		result[kind.kind] = made
	}

	// —— 看板（阶段自带）+ 卡片 ——
	board, _ := seedDataOf(c.get(f + "/board")).(map[string]any)
	lanes, _ := board["lanes"].([]any)
	todoPlan := []string{"接入支付沙箱", "下单链路压测准备", "订单查询接口联调",
		"购物车并发缺陷修复", "回归用例补齐"}
	for i := len(todoPlan); i < count; i++ {
		todoPlan = append(todoPlan, fmt.Sprintf("看板卡片 %03d", i+1))
	}
	todos := 0
	for i, title := range todoPlan {
		if len(lanes) == 0 {
			break
		}
		lane, _ := lanes[i%len(lanes)].(map[string]any)
		laneID, _ := lane["id"].(string)
		assignee := any(nil)
		if len(members) > 0 {
			assignee = members[i%len(members)]
		}
		if c.ok(c.post(f+"/todos", map[string]any{
			"laneId": laneID, "title": title, "description": "演示卡片",
			"priority": "MEDIUM", "assigneeId": assignee, "tags": []string{"演示"}}), "建卡片 "+title) != nil {
			todos++
		}
	}
	result["看板卡片"] = todos

	// —— 便签墙 ——
	palette := []string{"yellow", "green", "blue", "pink", "purple"}
	notePlan := []string{"本周目标：下单成功率 99.9%", "风险：库存服务不稳定",
		"联调环境：10.1.13.63", "值班：qa01 / dev01"}
	for i := len(notePlan); i < count; i++ {
		notePlan = append(notePlan, fmt.Sprintf("便签 %03d：待办 / 风险 / 记录", i+1))
	}
	wall := 0
	for i, text := range notePlan {
		col, row := i%5, i/5
		if c.ok(c.post(f+"/notes", map[string]any{
			"content": text, "color": palette[i%len(palette)],
			"x": 24 + col*240, "y": 24 + row*170, "w": 220, "h": 150}), "建墙便签") != nil {
			wall++
		}
	}
	result["便签墙"] = wall

	// 一个项目可以有**多个便签墙**：再建一个「发版计划」，往里放两张便签 + 手绘一笔
	cv := c.ok(c.post(f+"/canvases", map[string]any{"name": "发版计划"}), "建便签墙")
	if cv != nil {
		cid, _ := cv["id"].(string)
		if cid == "" {
			cid = fmt.Sprintf("%v", cv["id"])
		}
		for i, text := range []string{"1.20 发版：下单链路回归", "1.20 发版：灰度名单确认"} {
			c.post(f+"/notes", map[string]any{"content": text, "color": palette[i%len(palette)],
				"x": 24 + i*240, "y": 24, "w": 220, "h": 150, "canvasId": cid})
		}
		result["便签墙（多个）"] = true
		strokes := []any{
			map[string]any{"color": "#1677ff", "width": 3,
				"points": []any{[]any{24, 200}, []any{140, 250}, []any{260, 200}, []any{380, 240}}},
		}
		c.put(f+"/canvases/"+cid+"/strokes", map[string]any{"strokes": strokes})
	}
	// 「当前项目」便签墙是**只读聚合**——只读，不建。
	projCanvases, _ := seedDataOf(c.get(f + "/project-canvases")).([]any)
	seen := false
	for _, row := range projCanvases {
		if m, ok := row.(map[string]any); ok && cv != nil && m["id"] == cv["id"] {
			seen = true
		}
	}
	result["项目便签墙（只读聚合）"] = seen

	// —— 项目文档：5 种类型 + 分享链接 + 一篇个人文档 ——
	docs := seedBuildDocs(c, f)
	ids, _ := docs["文档已建"].([]float64)
	pd := c.ok(c.post("/api/v1/me/docs", map[string]any{
		"title": "我的测试笔记", "kind": "MARKDOWN",
		"content": "# 我的测试笔记\n\n只有本人可见的个人文档。"}), "建个人文档")
	result["个人文档"] = pd != nil
	if len(ids) > 0 {
		share := c.post(fmt.Sprintf("%s/docs/%v/share", f, ids[0]), map[string]any{})
		if sd, ok := share["data"].(map[string]any); ok {
			_, result["文档分享链接"] = sd["token"]
		}
	}
	result["文档"] = len(ids)

	// 运维中心（机器/动作/编排）：抽到 seedOps，控文件长度
	result["运维编排"] = seedOps(c, name)

	// —— 性能：场景 + 脚本 + 压力配置 + 高级配置 + 一次执行与报告 ——
	sc := c.ok(c.post(perf+"/scenarios", map[string]any{"name": "下单压测（演示）"}), "建测试场景")
	if sc != nil {
		sid, _ := sc["id"].(string)
		if sid == "" {
			sid = fmt.Sprintf("%v", sc["id"])
		}
		jmx := filepath.Join(RepoRoot(), "app", "frontend", "e2e", "fixture-smoke.jmx")
		if b, err := os.ReadFile(jmx); err == nil {
			c.upload(perf+"/scenarios/"+sid+"/files", "demo.jmx", b, map[string]string{"kind": "JMX"})
			parsed, _ := seedDataOf(c.post(perf+"/scenarios/"+sid+"/parse-jmx", map[string]any{})).(map[string]any)
			groups, _ := parsed["groups"].([]any)
			var items []any
			for i, g := range groups {
				gm, _ := g.(map[string]any)
				items = append(items, map[string]any{"groupName": gm["name"], "users": 50 + i*50,
					"mode": "DURATION", "durationSec": 600, "rampUpSec": 30, "stepSec": 10, "delaySec": 0,
					"onError": "CONTINUE", "rpsEnabled": i == 0, "rpsLimit": 200})
			}
			c.put(perf+"/scenarios/"+sid+"/group-pressures", map[string]any{"items": items})
			c.put(perf+"/scenarios/"+sid+"/run-config", map[string]any{"pool": "pool-1"})
			c.put(perf+"/scenarios/"+sid+"/advanced", map[string]any{
				"settings": map[string]any{"connectTimeoutMs": 10000, "responseTimeoutMs": 20000, "aggregateSec": 60},
				"domains": []any{map[string]any{"domain": "api.demo.local", "ip": "10.1.13.63", "enabled": true}},
				"csvDataSets": []any{},
				"variables": map[string]any{"ENV": []any{map[string]any{"name": "baseUrl", "value": "http://api.demo.local", "enabled": true}}, "JMETER": []any{}, "SYSTEM": []any{}}})
			// 监控配置是**工作空间级**，单独一条接口
			c.put(perf+"/monitors", map[string]any{"monitors": []any{
				map[string]any{"name": "压测机 1", "ip": "10.1.13.63", "port": 9100, "description": "首选"},
				map[string]any{"name": "压测机 2", "ip": "10.1.13.64", "port": 9100, "description": "备用"}}})
			result["测试场景"] = true
			result["压测线程组"] = len(groups)
			firstGroup := "线程组"
			if len(groups) > 0 {
				if gm, ok := groups[0].(map[string]any); ok {
					if n, ok := gm["name"].(string); ok {
						firstGroup = n
					}
				}
			}
			started, _ := seedDataOf(c.post(perf+"/scenarios/"+sid+"/start", map[string]any{
				"groups": []any{map[string]any{"groupName": firstGroup, "users": 50, "mode": "DURATION",
					"durationSec": 600, "onError": "CONTINUE"}},
				"parallel": true, "onError": "CONTINUE"})).(map[string]any)
			if started != nil {
				if id, ok := started["id"].(string); ok && id != "" {
					c.post(perf+"/executions/"+id+"/report", map[string]any{
						"status": "SUCCESS", "durationMs": 60000,
						"metrics": map[string]any{"totalSamples": 120000, "successSamples": 119640, "failSamples": 360,
							"avgRt": 42.5, "maxRt": 1200, "p95Rt": 96, "avgTps": 1980},
						"samplers": []any{map[string]any{"label": "下单", "samples": 120000, "failures": 360, "avgRt": 42.5, "p95Rt": 96, "avgTps": 1980}},
						"errors": []any{map[string]any{"sampler": "下单", "errorType": "Timeout", "message": "读超时", "count": 360}}})
					result["测试记录"] = true
				}
			}
			// 只造计划，不真跑（跑会给执行机留一条 PENDING 执行）
			// S-254/S-255 新契约：编排 scenes[] 引用场景（压力在场景侧，这里只引用）
			if c.ok(c.post(perf+"/perf-plans", map[string]any{
				"name": "夜间压测（演示）", "triggerType": "ONCE", "scheduledAt": "2026-10-20 02:00:00",
				"scenes": []any{map[string]any{"sceneId": sid, "parallel": true, "waitSec": 5}}}), "建压测计划") != nil {
				result["压测计划"] = true
			}
		}
	}

	// —— 挡板工具：登记一个外部挡板服务 ——
	result["挡板服务"] = c.ok(c.post("/api/v1/mock-services", map[string]any{
		"name": "订单查询挡板", "address": "10.1.13.80", "port": 8080,
		"description": "挡住订单查询依赖"}), "登记外部挡板服务") != nil

	// —— 通知渠道 ——
	result["通知渠道"] = c.ok(c.post("/api/v1/notification-channels", map[string]any{
		"name": name + " 邮件通知", "type": "EMAIL", "enabled": true,
		"config": map[string]any{"to": []string{"qa@example.com"}}}), "建通知渠道") != nil

	return result
}

func runSeedDemo(args []string) error {
	base := strings.TrimRight(flagOr(args, "--base", "http://localhost:8080"), "/")
	report.Header("准备管理员")
	if !seedEnsureAdmin(base) {
		return fmt.Errorf("管理员注册/登录失败")
	}
	token := seedLogin(base, envOr("ADMIN_USER", "admin"), envOr("ADMIN_PASSWORD", "Admin@123456"))
	if token == "" {
		return fmt.Errorf("管理员登录失败")
	}
	c := &seedClient{base: base, token: token}

	report.Header("灌演示数据")
	for _, s := range []struct{ code, name string }{{"mall", "电商平台"}, {"pay", "支付网关"}} {
		c.ok(c.post("/api/v1/systems", map[string]any{"name": s.name, "code": s.code}), "建系统 "+s.code)
	}
	var members []string
	for _, u := range []struct{ username, nickname string }{
		{"qa01", "小测一号"}, {"qa02", "小测二号"}, {"dev01", "开发一号"}} {
		made := c.ok(c.post("/api/v1/users", map[string]any{
			"username": u.username, "password": "Demo@123456", "nickname": u.nickname, "roles": []any{}}), "建用户 "+u.username)
		if made != nil {
			members = append(members, fmt.Sprintf("%v", made["id"]))
		}
	}
	report.Info("用户 %d 个 / 系统 2 个", len(members))

	// 执行机：管理员先预建节点 + 服务账号（EXECUTOR 角色带 executor:manage），再用该账号注册上线
	c.post("/api/v1/nodes", map[string]any{"name": "agent-demo", "concurrency": 2})
	c.post("/api/v1/roles", map[string]any{"code": "EXECUTOR", "name": "执行机角色"})
	roles := seedDataOf(c.get("/api/v1/roles"))
	var roleList []any
	switch t := roles.(type) {
	case []any:
		roleList = t
	case map[string]any:
		roleList, _ = t["list"].([]any)
	}
	for _, row := range roleList {
		if m, ok := row.(map[string]any); ok && m["code"] == "EXECUTOR" {
			c.post(fmt.Sprintf("/api/v1/roles/%v/permissions", m["id"]), map[string]any{
				"permissionCodes": []string{"executor:manage", "executor:view", "scenario:manage", "scenario:view"}})
		}
	}
	c.post("/api/v1/users", map[string]any{"username": "executor-demo", "password": "Demo@123456",
		"nickname": "执行机", "roles": []string{"EXECUTOR"}})
	if et := seedLogin(base, "executor-demo", "Demo@123456"); et != "" {
		(&seedClient{base: base, token: et}).post("/api/v1/nodes/register",
			map[string]any{"name": "agent-demo", "address": "127.0.0.1"})
	}

	// 个人便签：只在顶层造一份（不给每个项目重复造）；已有则跳过
	if seedListLen(seedDataOf(c.get("/api/v1/me/notes"))) == 0 {
		palette := []string{"yellow", "green", "blue"}
		for i, text := range []string{"个人待办：核对发版清单", "记一下：订单超时阈值", "周一评审材料"} {
			c.post("/api/v1/me/notes", map[string]any{"content": text, "color": palette[i%len(palette)],
				"x": 24 + i*240, "y": 24, "w": 220, "h": 150})
		}
	}

	rp := seedProject(c, "trade", "交易中台", "mall", members)
	seedProject(c, "goods", "商品服务", "mall", members)
	seedProject(c, "cashier", "收银台", "pay", members)
	var keys []string
	for k := range rp {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var parts []string
	for i, k := range keys {
		if i >= 8 {
			break
		}
		parts = append(parts, fmt.Sprintf("%s×%v", k, rp[k]))
	}
	report.Info("已灌 3 个项目：%s", strings.Join(parts, "、"))

	report.Header("逐项核对")
	checks := seedVerify(c, rp, seedCount())
	passed := 0
	for _, ck := range checks {
		mark := "FAIL"
		if ck.OK {
			mark = "OK  "
			passed++
		}
		fmt.Printf("  [%s] %-10s %s\n", mark, ck.Feature, ck.Detail)
	}
	fmt.Println()
	if len(c.warnings) > 0 {
		report.Info("灌数据时的非致命警告 %d 条：", len(c.warnings))
		for i, w := range c.warnings {
			if i >= 10 {
				break
			}
			fmt.Println("   - " + w)
		}
	}
	report.Info("功能点核对 %d/%d 通过", passed, len(checks))
	if passed != len(checks) {
		return fmt.Errorf("功能点核对 %d/%d 通过", passed, len(checks))
	}
	return nil
}