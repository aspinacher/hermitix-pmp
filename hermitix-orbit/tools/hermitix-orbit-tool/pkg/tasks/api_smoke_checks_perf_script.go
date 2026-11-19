package tasks

import (
	"fmt"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// runPerfScriptChecks 脚本确认表与调试（T-23 片 A 首批，由 Python perf_smoke.py 按现行语义重写）。
// 前置：runPerfChecks 已建场景并上传 JMX 固件（当前脚本可用）。
// truthyBool 断言值取布尔（兼容数字形态：active/enabled 列以 1/0 回）。
func truthyBool(v any) bool {
	if b, ok := v.(bool); ok {
		return b
	}
	if n, ok := v.(float64); ok {
		return n != 0
	}
	return false
}

func runPerfScriptChecks(c *Checks, P string, sid int64) {
	report.Header("脚本确认表与调试（T-23 片 A）")
	base := fmt.Sprintf("%s/scenarios/%d", P, sid)

	// 确认表：GET 产出确认项矩阵（9 个确认键 + hasScript 标记）
	checklist := c.getExpect("确认表产出确认项（矩阵）", base+"/script-checklist", 0)
	items, _ := checklist["items"].([]any)
	keys := map[string]bool{}
	for _, it := range items {
		if m, ok := it.(map[string]any); ok {
			keys[stringValue(m["key"])] = true
		}
	}
	c.truthy("确认表含全部 9 个确认键", len(keys) == 9, fmt.Sprintf("共 %d 键：%v", len(keys), keys))
	_, hasScript := checklist["hasScript"]
	c.truthy("确认表带 hasScript 标记", hasScript, fmt.Sprintf("hasScript=%v", checklist["hasScript"]))

	// 人工复核写入并读回（复核值优先于自动判定——S-224 口径）
	saved := c.postExpect("确认表人工复核写入", base+"/script-checklist", map[string]any{
		"items": []any{map[string]any{"key": "assertion", "satisfied": true, "note": "冒烟复核"}},
	}, 0)
	updated := numberValue(saved["updated"])
	c.truthy("复核写入返回 updated", updated >= 1, fmt.Sprintf("%v", saved))
	checklist2 := c.getExpect("确认表复核读回", base+"/script-checklist", 0)
	found := false
	if items2, ok := checklist2["items"].([]any); ok {
		for _, it := range items2 {
			if m, ok := it.(map[string]any); ok && stringValue(m["key"]) == "assertion" {
				if bb, okb := m["satisfied"].(bool); okb {
					found = bb
				}
			}
		}
	}
	c.truthy("复核值覆盖自动判定（assertion satisfied=true）", found, fmt.Sprintf("%v", checklist2))

	// 脚本调试：静态检查（当前脚本可解析、线程组非空 → ok=true）
	debug := c.postExpect("脚本调试通过", base+"/debug-script", map[string]any{}, 0)
	debugOk, _ := debug["ok"].(bool)
	c.truthy("调试判定 ok=true（当前脚本可解析）", debugOk,
		fmt.Sprintf("source=%v diagnostics=%v", debug["source"], debug["diagnostics"]))

	// 脚本树：元件树非空
	tree := c.getExpect("脚本树可读", base+"/script-tree", 0)
	treeLen := len(toGroups(tree))
	if treeLen == 0 {
		if arr, ok := toSlice(tree); ok {
			treeLen = len(arr)
		} else if m := toMap(tree); m != nil {
			treeLen = len(m)
		}
	}
	c.truthy("脚本树非空（元件树）", treeLen > 0, fmt.Sprintf("tree=%v", tree))
	// 父种类校验（T-23 片 A 尾）：op=catalog 取定时器 → 加进线程组 → 「HTTP 请求」不能加在定时器下（1004）
	opsPath := base + "/script/element/ops"
	catalogResp := c.postExpect("元件目录可读（op=catalog）", opsPath, map[string]any{"op": "catalog"}, 0)
	timerKey := ""
	if catalog, ok := catalogResp["catalog"].([]any); ok {
		for _, row := range catalog {
			if m, ok := row.(map[string]any); ok && stringValue(m["category"]) == "定时器" {
				timerKey = stringValue(m["key"])
				break
			}
		}
	}
	c.truthy("元件目录含定时器", timerKey != "", fmt.Sprintf("timerKey=%q", timerKey))
	if timerKey != "" {
		treeForAdd := c.expectList("脚本树可读（父种类校验用）", c.get(base+"/script-tree"), 0)
		var threadNode, timerNode map[string]any
		var walk func(nodes []map[string]any)
		walk = func(nodes []map[string]any) {
			for _, n := range nodes {
				if threadNode == nil && stringValue(n["kind"]) == "THREAD" {
					threadNode = n
				}
				if timerNode == nil && stringValue(n["kind"]) == "TIMER" {
					timerNode = n
				}
				if kids, ok := n["children"].([]any); ok {
					walk(toGroups(kids))
				}
			}
		}
		walk(treeForAdd)
		if threadNode != nil {
			c.postExpect("加定时器进线程组（父种类校验前置）", opsPath,
				map[string]any{"op": "add", "path": threadNode["id"], "key": timerKey}, 0)
		}
		tree2 := c.expectList("脚本树可读（加定时器后）", c.get(base+"/script-tree"), 0)
		walk(tree2)
		if timerNode != nil {
			c.postExpect("父种类校验：「HTTP 请求」不能加在定时器下（1004）", opsPath,
				map[string]any{"op": "add", "path": timerNode["id"], "key": "http"}, 1004)
		} else {
			c.truthy("父种类校验（加定时器未落树，跳过）", false, "加定时器后树中无 TIMER 节点")
		}
	}

	// ── 批次二：监听器白名单 / 高级配置 / 脚本文件链（save-as/rename/activate/state/restore）──

	// 监听器白名单：默认值存在 + 可配置写回读得到（S-108 能力码）
	settings := c.getExpect("监听器白名单可读（perf-settings）", P+"/perf-settings", 0)
	defWL := stringValue(settings["defaultListenerWhitelist"])
	c.truthy("监听器白名单有默认值", len(defWL) > 0, fmt.Sprintf("default=%q", defWL))
	origWL := stringValue(settings["listenerWhitelist"])
	c.putExpect("监听器白名单写回", P+"/perf-settings", map[string]any{"listenerWhitelist": "SummaryReport"}, 0)
	settings2 := c.getExpect("监听器白名单读回", P+"/perf-settings", 0)
	c.truthy("监听器白名单可配置（写回后读得到）", contains(stringValue(settings2["listenerWhitelist"]), "SummaryReport"),
		fmt.Sprintf("listenerWhitelist=%v", settings2["listenerWhitelist"]))
	c.putExpect("监听器白名单恢复", P+"/perf-settings", map[string]any{"listenerWhitelist": origWL}, 0)

	// 高级配置：默认值（日志级别 ERROR）+ 保存读回 + 非法回落
	adv := c.getExpect("高级配置可读", base+"/advanced", 0)
	advSettings, _ := adv["settings"].(map[string]any)
	c.truthy("高级配置默认值（settings 非空）", len(advSettings) > 0, fmt.Sprintf("%v", adv))
	c.truthy("高级配置默认日志级别 ERROR", stringValue(advSettings["logLevel"]) == "ERROR",
		fmt.Sprintf("logLevel=%v", advSettings["logLevel"]))
	advSettings["logLevel"] = "INFO"
	c.putExpect("高级配置保存（日志级别 INFO）", base+"/advanced", map[string]any{"settings": advSettings}, 0)
	adv2 := c.getExpect("高级配置读回", base+"/advanced", 0)
	advSettings2, _ := adv2["settings"].(map[string]any)
	c.truthy("日志级别保存并读回（INFO）", stringValue(advSettings2["logLevel"]) == "INFO",
		fmt.Sprintf("logLevel=%v", advSettings2["logLevel"]))
	advSettings2["logLevel"] = "BOGUS"
	c.putExpect("高级配置保存（非法级别）", base+"/advanced", map[string]any{"settings": advSettings2}, 0)
	adv3 := c.getExpect("高级配置读回（非法后）", base+"/advanced", 0)
	advSettings3, _ := adv3["settings"].(map[string]any)
	c.truthy("非法日志级别回落 ERROR", stringValue(advSettings3["logLevel"]) == "ERROR",
		fmt.Sprintf("logLevel=%v", advSettings3["logLevel"]))

	// 高级配置：域名 + 变量保存读回（形状照 seed/前端契约）
	advSettings3["logLevel"] = "ERROR"
	putAdv := map[string]any{"settings": advSettings3,
		"domains": []any{map[string]any{"domain": "smoke.local", "ip": "10.1.1.63", "enabled": true}},
		"variables": map[string]any{"ENV": []any{map[string]any{"name": "smokeKey", "value": "smokeVal", "enabled": true}}}}
	c.putExpect("高级配置保存（域名/变量）", base+"/advanced", putAdv, 0)
	adv4 := c.getExpect("高级配置读回（域名/变量）", base+"/advanced", 0)
	domainsHit := false
	if arr, ok := adv4["domains"].([]any); ok {
		for _, row := range arr {
			if m, ok := row.(map[string]any); ok && stringValue(m["domain"]) == "smoke.local" {
				domainsHit = true
			}
		}
	}
	c.truthy("域名保存并读回（smoke.local）", domainsHit, fmt.Sprintf("%v", adv4["domains"]))
	varsHit := false
	if varsMap, ok := adv4["variables"].(map[string]any); ok {
		if env, ok := varsMap["ENV"].([]any); ok {
			for _, row := range env {
				if m, ok := row.(map[string]any); ok && stringValue(m["name"]) == "smokeKey" {
					varsHit = true
				}
			}
		}
	}
	c.truthy("变量保存并读回（smokeKey）", varsHit, fmt.Sprintf("%v", adv4["variables"]))

	// 脚本文件链：save-as → 进列表且 active → rename → active 同步 → activate → restore
	files := c.expectList("脚本文件可列", c.get(base+"/files"), 0)
	activeFid := int64(0)
	for _, row := range files {
		if b, ok := row["active"].(bool); ok && b {
			activeFid = numberValue(row["id"])
			break
		}
	}
	current := c.getExpect("当前脚本内容可读", base+"/script", 0)
	content := stringValue(current["content"])
	if content == "" {
		content = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><jmeterTestPlan version=\"1.2\"><hashTree></hashTree></jmeterTestPlan>"
	}
	saveAs := c.postExpect("另存脚本为新文件", base+"/script/save-as", map[string]any{"filename": "smoke-copy.jmx", "content": content}, 0)
	copiedFid := numberValue(saveAs["fileId"])
	c.truthy("另存返回新版本号", numberValue(saveAs["version"]) > 0, fmt.Sprintf("%v", saveAs))
	files2 := c.expectList("脚本文件可列（save-as 后）", c.get(base+"/files"), 0)
	copiedActive := false
	renamed := false
	if copiedFid > 0 {
		for _, row := range files2 {
			if numberValue(row["id"]) == copiedFid {
				copiedActive = truthyBool(row["active"])
			}
		}
	}
	c.truthy("另存的文件进列表且标为当前脚本", copiedActive, fmt.Sprintf("%v", files2))
	if copiedFid > 0 {
		renamedResp := c.postExpect("重命名脚本文件（返回新名）", fmt.Sprintf("%s/files/%d/rename", base, copiedFid),
			map[string]any{"filename": "smoke-renamed.jmx"}, 0)
		renamed = stringValue(renamedResp["filename"]) == "smoke-renamed.jmx"
		c.truthy("重命名后仍标为当前脚本（版本链文件名同步）", renamed, fmt.Sprintf("%v", renamedResp))
		act := c.postExpect("启用场景 → 生成新脚本版本", fmt.Sprintf("%s/files/%d/activate", base, copiedFid), map[string]any{}, 0)
		c.truthy("activate 返回新版本号", numberValue(act["version"]) > 0, fmt.Sprintf("%v", act))
	}
	_ = activeFid
	c.putExpect("文件启用状态按勾选写入", base+"/files/state", map[string]any{"enabledFileIds": []any{copiedFid}}, 0)
	versions := c.expectList("脚本版本链可读", c.get(base+"/script/versions"), 0)
	c.truthy("脚本版本链非空", len(versions) > 0, fmt.Sprintf("共 %d 版", len(versions)))
	if len(versions) > 0 {
		vid := numberValue(versions[0]["id"])
		restored := c.postExpect("版本回滚 restore", fmt.Sprintf("%s/script/versions/%d/restore", base, vid), map[string]any{}, 0)
		c.truthy("restore 后 switched=true", truthyBool(restored["switched"]), fmt.Sprintf("%v", restored))
	}

	// ── 片 B：报告与迭代（自备执行：start → report 回传，再验导出/正式报告/调优/模板/归属）──
	pressures := c.expectList("压力配置（片 B 取线程组名）", c.get(base+"/group-pressures"), 0)
	groupName := "线程组"
	if len(pressures) > 0 {
		if gn := stringValue(pressures[0]["groupName"]); gn != "" {
			groupName = gn
		}
	}
	started := c.postExpect("立即执行（片 B 自备执行）", base+"/start", map[string]any{
		"groups": []any{map[string]any{"groupName": groupName, "users": 5, "mode": "DURATION",
			"durationSec": 60, "onError": "CONTINUE"}}, "parallel": true, "onError": "CONTINUE"}, 0)
	eid := numberValue(started["id"])
	c.truthy("执行已登记（片 B 前置）", eid > 0, fmt.Sprintf("%v", started))
	c.postExpect("报告回传（片 B 前置）", fmt.Sprintf("%s/executions/%d/report", P, eid), map[string]any{
		"status": "SUCCESS", "durationMs": 60000,
		"metrics": map[string]any{"totalSamples": 30000, "successSamples": 29900, "failSamples": 100,
			"avgRt": 42.5, "maxRt": 1200, "p95Rt": 96, "avgTps": 500},
		"samplers": []any{map[string]any{"label": groupName, "samples": 30000, "failures": 100, "avgRt": 42.5, "p95Rt": 96, "avgTps": 500}},
		"errors": []any{map[string]any{"sampler": groupName, "errorType": "Timeout", "message": "读超时", "count": 100}}}, 0)

	exp := c.getExpect("导出该次运行的脚本+配置", fmt.Sprintf("%s/executions/%d/export", P, eid), 0)
	c.truthy("导出为 zip（base64 内容非空）", strings.HasSuffix(stringValue(exp["filename"]), ".zip") && len(stringValue(exp["content"])) > 100,
		fmt.Sprintf("filename=%v len=%d", exp["filename"], len(stringValue(exp["content"]))))

	madeDoc := c.postExpect("生成正式测试报告（Markdown）", fmt.Sprintf("%s/executions/%d/report-doc", P, eid), map[string]any{}, 0)
	c.truthy("正式报告含结果指标（content 非空）", len(stringValue(madeDoc["content"])) > 100,
		fmt.Sprintf("len=%d", len(stringValue(madeDoc["content"]))))
	gotDoc := c.getExpect("正式报告读回", fmt.Sprintf("%s/executions/%d/report-doc", P, eid), 0)
	c.truthy("正式报告读回（已生成）", truthyBool(gotDoc["exists"]), fmt.Sprintf("%v", gotDoc))

	madeTuning := c.postExpect("生成调优报告", fmt.Sprintf("%s/executions/%d/tuning-report", P, eid), map[string]any{}, 0)
	tuningText := stringValue(madeTuning["content"])
	c.truthy("调优报告含瓶颈分析与建议", contains(tuningText, "调优报告") && contains(tuningText, "瓶颈分析") && contains(tuningText, "调优建议"),
		fmt.Sprintf("len=%d", len(tuningText)))
	gotTuning := c.getExpect("调优报告读回", fmt.Sprintf("%s/executions/%d/tuning-report", P, eid), 0)
	c.truthy("调优报告读回（已生成）", truthyBool(gotTuning["exists"]), fmt.Sprintf("%v", gotTuning))

	madeTpl := c.postExpect("报告模板可新增（返回 id）", P+"/report-templates", map[string]any{
		"name": "冒烟模板", "scope": "性能", "body": "# 冒烟报告 {{scenarioName}}（{{executionId}}）"}, 0)
	c.truthy("报告模板返回 id", numberValue(madeTpl["id"]) > 0, fmt.Sprintf("%v", madeTpl))
	tpls := c.expectList("报告模板可列出", c.get(P+"/report-templates"), 0)
	tplHit := false
	for _, row := range tpls {
		if stringValue(row["name"]) == "冒烟模板" {
			tplHit = true
		}
	}
	c.truthy("报告模板可列出", tplHit, fmt.Sprintf("共 %d 个", len(tpls)))
	regen := c.postExpect("生成报告采用模板正文", fmt.Sprintf("%s/executions/%d/report-doc", P, eid), map[string]any{}, 0)
	regenText := stringValue(regen["content"])
	c.truthy("生成报告采用模板正文（占位符已替换）", contains(regenText, "冒烟报告") && !contains(regenText, "{{"),
		fmt.Sprintf("len=%d", len(regenText)))

	proj := strings.TrimSuffix(P, "/"+c.fallback("workspace.aliasP", "performance"))
	iterMade := c.postExpect("建压测迭代", proj+"/iterations", map[string]any{"name": "冒烟-压测迭代"}, 0)
	iterId := numberValue(iterMade["id"])
	if iterId > 0 {
		c.postExpect("执行可归入迭代", P+"/executions/iteration", map[string]any{"executionIds": []any{eid}, "iterationId": iterId}, 0)
		// 迭代名在执行列表的**展示**由前端联查（S-138 时代曾后端带出；现行列表不带——
		// smoke 锁契约（归入/清除两个口），不锁展示层字段名）
		c.expectList("执行列表（归迭代后）", c.get(P+"/executions"), 0)
		c.postExpect("执行可清除迭代归属", P+"/executions/iteration", map[string]any{"executionIds": []any{eid}}, 0)
	} else {
		c.truthy("执行可归入迭代（建迭代失败，跳过归属断言）", false, fmt.Sprintf("%v", iterMade))
	}
}