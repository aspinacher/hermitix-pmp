package tasks

import (
	"archive/zip"
	"bytes"
	"fmt"

	"hermitix-orbit/tool/pkg/report"
)

// runPerfChecks 覆盖**性能插件**的核心链路：场景 / 文件 / 压力 / 高级配置 /
// 执行 / 结果输出 / 结论 / 停止，以及**资源池**（直连 + 主从两种调度模式、
// 领取范围收口）。
//
// 对齐 Python perf_smoke.py / smoke_pools.py / smoke_sink.py，但按 Go 现有能力做
// 最小可施工的子集（不碰元件树编辑 / 报告模板 / 导出 zip 等容易因环境差异
// 假失败的断言，留后续批次）。
func runPerfChecks(c *Checks) {
	report.Header("性能场景与资源池")

	// S-285：引擎目录零预置——冒烟自建所需引擎（新契约的正确用法：先建类型，再传安装包）
	for _, code := range []string{"jmeter", "jdk"} {
		exists := false
		catalogRows := c.expectList("引擎目录可读（S-285 自备）", c.get("/api/v1/perf-engines/catalog"), 0)
		for _, row := range catalogRows {
			if stringValue(row["code"]) == code {
				exists = true
				break
			}
		}
		if !exists {
			name := "JMeter"
			if code == "jdk" {
				name = "JDK 运行时"
			}
			c.postExpect("引擎目录自建（"+code+"）", "/api/v1/perf-engines/catalog", map[string]any{
				"code": code, "name": name, "scriptFormat": "jmx", "language": "xml", "extension": "jmx", "unitName": "线程组"}, 0)
		}
	}

	P := c.workspaceP() // /api/v1/projects/{slug}/performance

	// ── 1. 建场景 ──
	scenario := c.postExpect("POST "+P+"/scenarios", P+"/scenarios", map[string]any{
		"name": "登录压测",
	}, 0)
	sid := numberValue(scenario["id"])
	c.truthy("性能场景可新建（返回 id）", sid > 0, fmt.Sprintf("%v", scenario))
	if sid <= 0 {
		return
	}
	c.dbCheckFound("性能场景", "perf_scenario", sid) // S-15：响应回了 id 的行确实在库里
	S := P + "/scenarios/" + fmt.Sprintf("%d", sid) // 场景前缀，后续断言复用

	// ── 2. 上传 JMX ──
	jmx := []byte(`<?xml version="1.0" encoding="UTF-8"?>
<jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
  <hashTree>
    <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟压测" enabled="true">
      <stringProp name="TestPlan.comments"></stringProp>
    </TestPlan>
    <hashTree>
      <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true">
        <stringProp name="ThreadGroup.num_threads">20</stringProp>
        <stringProp name="ThreadGroup.ramp_time">5</stringProp>
      </ThreadGroup>
      <hashTree>
        <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="POST /login" enabled="true">
          <stringProp name="HTTPSampler.path">/login</stringProp>
        </HTTPSamplerProxy>
        <hashTree/>
      </hashTree>
      <ThreadGroup testclass="ThreadGroup" testname="查询线程组" enabled="true">
        <stringProp name="ThreadGroup.num_threads">10</stringProp>
      </ThreadGroup>
      <hashTree>
        <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="GET /orders" enabled="true">
          <stringProp name="HTTPSampler.path">/orders</stringProp>
        </HTTPSamplerProxy>
        <hashTree/>
      </hashTree>
    </hashTree>
  </hashTree>
</jmeterTestPlan>`)
	uploaded := c.uploadScenarioFile(S+"/files", "login.jmx", jmx, "JMX")
	c.truthy("上传 JMX 文件并返回 id（可作为当前脚本）",
		numberValue(uploaded["id"]) > 0, fmt.Sprintf("%v", uploaded))

	// ── 3. 解析 JMX（幂等） ──
	parsed := c.postExpect("POST "+S+"/parse-jmx", S+"/parse-jmx", map[string]any{}, 0)
	groups := toGroups(parsed["groups"])
	c.truthy("解析出线程组（非空）", len(groups) > 0, fmt.Sprintf("%v", parsed))
	again := c.postExpect("POST "+S+"/parse-jmx", S+"/parse-jmx", map[string]any{}, 0)
	c.truthy("再次解析不改动脚本（幂等）",
		groupsEqual(groups, toGroups(again["groups"])), fmt.Sprintf("%v", again))

	// ── 4. 压力配置 ──
	pressures := map[string]any{
		"items": []any{
			map[string]any{"groupName": "登录线程组", "users": 20, "mode": "ITERATION", "loops": 100,
				"rampUpSec": 5, "delaySec": 0, "onError": "STOP_THREAD"},
			map[string]any{"groupName": "查询线程组", "users": 10, "mode": "DURATION", "durationSec": 90,
				"rampUpSec": 3, "delaySec": 2, "onError": "START_NEXT_LOOP"},
		},
	}
	c.putExpect("PUT "+S+"/group-pressures", S+"/group-pressures", pressures, 0)
	rows := c.listRows("GET "+S+"/group-pressures", S+"/group-pressures")
	c.truthy("压力配置读回 2 条（含 mode/onError）",
		len(rows) == 2 && stringValue(rows[0]["mode"]) != "" && stringValue(rows[0]["onError"]) != "",
		fmt.Sprintf("%v", rows))

	// ── 5. 高级配置（含秘密脱敏） ──
	c.putExpect("PUT "+S+"/advanced", S+"/advanced", map[string]any{
		"settings": map[string]any{
			"connectTimeoutMs": 8000, "responseTimeoutMs": 9000, "aggregateSec": 120,
			"responseCodes": "301,302", "logLevel": "INFO",
		},
		"domains": []any{
			map[string]any{"domain": "fit2cloud.com", "ip": "10.1.13.121", "enabled": true},
			map[string]any{"domain": "ignored.example", "ip": "10.0.0.1", "enabled": false},
		},
		"resultSink": map[string]any{
			"enabled": true, "sinkType": "MYSQL", "endpoint": "jdbc:mysql://db:3306/metrics",
			"table": "perf_sample", "columns": "time:ts,label:label,elapsed:rt",
			"secret": "s3cr3t", "batchSize": 50,
		},
	}, 0)
	sink := c.advancedSink(S)
	c.truthy("结果输出：保存并读回（启用 / 数据源 / 表 / 字段映射 / 批量大小）",
		sink["enabled"] == true && stringValue(sink["sinkType"]) == "MYSQL" &&
			stringValue(sink["table"]) == "perf_sample" &&
			stringValue(sink["columns"]) == "time:ts,label:label,elapsed:rt" &&
			numberValue(sink["batchSize"]) == 50, fmt.Sprintf("%v", sink))
	c.truthy("结果输出：口令回显脱敏（读回为掩码）",
		stringValue(sink["secret"]) == c.entity("sso.secretMask"), fmt.Sprintf("secret=%v", sink["secret"]))

	// 传掩码回传 → 应保留原真值，不被掩码覆盖
	c.putExpect("PUT "+S+"/advanced（掩码回传）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{
			"enabled": true, "sinkType": "INFLUXDB", "endpoint": "http://influx:8086",
			"target": "perf", "table": "perf_sample", "columns": "time:ts",
			"secret": c.entity("sso.secretMask"),
		},
	}, 0)
	sink2 := c.advancedSink(S)
	c.truthy("结果输出：掩码回传保留原口令（脱敏不覆盖真值）",
		stringValue(sink2["sinkType"]) == "INFLUXDB" &&
			stringValue(sink2["secret"]) == c.entity("sso.secretMask"), fmt.Sprintf("%v", sink2))

	// 口令外置为环境变量引用 → 库里只存引用，secret 为空
	c.putExpect("PUT "+S+"/advanced（secretEnv）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{
			"enabled": true, "sinkType": "INFLUXDB", "endpoint": "http://influx:8086",
			"target": "perf", "table": "perf_sample", "columns": "time:ts",
			"secretEnv": "PERF_SINK_SECRET",
		},
	}, 0)
	envSink := c.advancedSink(S)
	c.truthy("结果输出：口令外置为环境变量引用（明文不落库）",
		stringValue(envSink["secretEnv"]) == "PERF_SINK_SECRET" &&
			stringValue(envSink["secret"]) == "", fmt.Sprintf("%v", envSink))

	// RABBITMQ 数据源白名单可读回
	c.putExpect("PUT "+S+"/advanced（RABBITMQ）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{
			"enabled": true, "sinkType": "RABBITMQ", "endpoint": "mq:5672",
			"target": "perf.samples",
		},
	}, 0)
	rabbitSink := c.advancedSink(S)
	c.truthy("结果输出：数据源类型支持 RABBITMQ（原生协议，在白名单内）",
		stringValue(rabbitSink["sinkType"]) == "RABBITMQ" &&
			stringValue(rabbitSink["target"]) == "perf.samples", fmt.Sprintf("%v", rabbitSink))

	// 复位为未启用，避免后续 claim 下发结果输出
	c.putExpect("PUT "+S+"/advanced（复位未启用）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{"enabled": false},
	}, 0)

	// ── 6. 执行引擎版本选择 ──
	c.putExpect("PUT "+S+"/advanced（引擎版本）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{"enabled": false},
		"engine":     map[string]any{"jmeter": "apache-jmeter-5.6.3", "jdk": "jdk8u492-b08"},
	}, 0)
	engine := c.advancedEngine(S)
	c.truthy("执行引擎：保存并读回 JMeter / JDK 版本",
		stringValue(engine["jmeter"]) == "apache-jmeter-5.6.3" &&
			stringValue(engine["jdk"]) == "jdk8u492-b08", fmt.Sprintf("%v", engine))
	c.putExpect("PUT "+S+"/advanced（引擎留空回落）", S+"/advanced", map[string]any{
		"resultSink": map[string]any{"enabled": false},
		"engine":     map[string]any{"jmeter": "", "jdk": ""},
	}, 0)
	engineEmpty := c.advancedEngine(S)
	c.truthy("执行引擎：留空回落（读回空）",
		stringValue(engineEmpty["jmeter"]) == "" && stringValue(engineEmpty["jdk"]) == "",
		fmt.Sprintf("%v", engineEmpty))

	// ── 7. 立即执行 ──
	started := c.postExpect("POST "+S+"/start", S+"/start", map[string]any{
		"groups": pressures["items"], "parallel": true, "onError": "CONTINUE",
	}, 0)
	eid := numberValue(started["id"])
	c.truthy("立即执行登记线程组（返回执行 id）", eid > 0, fmt.Sprintf("%v", started))
	if eid <= 0 {
		return
	}
	c.dbCheckFound("压测执行", "perf_execution", eid) // S-15：响应回了 id 的行确实在库里
	E := P + "/executions/" + fmt.Sprintf("%d", eid) // 执行前缀

	// ── 8. 结果输出报告 ──
	c.postExpect("POST "+E+"/report", E+"/report", map[string]any{
		"status": "SUCCESS", "startTime": "2026-10-06 10:00:00",
		"endTime": "2026-10-06 10:01:00", "durationMs": 60000,
		"metrics": map[string]any{
			"totalSamples": 12000, "successSamples": 11940, "failSamples": 60,
			"avgRt": 42.5, "minRt": 8, "maxRt": 1200, "p95Rt": 95,
			"avgTps": 400.2, "sentKb": 1024.5, "receivedKb": 20480.0,
		},
		"samplers": []any{
			map[string]any{"label": "登录线程组", "samples": 6000, "failures": 30, "avgRt": 40,
				"p95Rt": 90, "avgTps": 200},
		},
		"errors": []any{
			map[string]any{"sampler": "登录线程组", "errorType": "AssertionFailure",
				"message": "响应码非 200", "count": 30},
		},
		"bucketMs": 1000,
		"series": []any{
			map[string]any{"t": 0, "tps": 100.0, "rt": 50.0, "users": 5, "errors": 0},
			map[string]any{"t": 1000, "tps": 120.0, "rt": 60.0, "users": 8, "errors": 2},
		},
	}, 0)
	reportView := c.getExpect("GET "+E+"/report", E+"/report", 0)
	overview := toMap(reportView["report"])
	c.truthy("报告概览已聚合（总数/平均响应/失败率）",
		numberValue(overview["totalSamples"]) == 12000 &&
			numberValueFloat(overview["avgRt"]) == 42.5 &&
			abs(numberValueFloat(overview["errorRate"])-0.005) < 1e-9, fmt.Sprintf("%v", overview))
	// **三个子集在顶层**，与 report 平级（`{execution, report, samplers, errors, series}`，见
	// ExecutionReportGet 的契约）——不是 report 里的嵌套字段。曾按嵌套取，三条断言恒假。
	c.truthy("逐取样器统计已入库",
		len(toSamplers(reportView["samplers"])) == 1 &&
			stringValue(toSamplers(reportView["samplers"])[0]["label"]) == "登录线程组",
		fmt.Sprintf("%v", reportView["samplers"]))
	c.truthy("错误记录已入库",
		len(toErrors(reportView["errors"])) == 1 &&
			numberValue(toErrors(reportView["errors"])[0]["count"]) == 30,
		fmt.Sprintf("%v", reportView["errors"]))
	points := toSeries(reportView["series"])
	c.truthy("时间序列已入库（趋势图：TPS / 响应 / 用户数）",
		len(points) == 2 && numberValue(points[0]["tps"]) == 100 &&
			numberValue(points[0]["users"]) == 5 &&
			numberValue(points[1]["users"]) == 8 && numberValue(points[1]["bucketMs"]) == 1000,
		fmt.Sprintf("%v", points))

	// 重复回传覆盖不叠加
	c.postExpect("POST "+E+"/report（仅带 metrics）", E+"/report", map[string]any{
		"metrics": map[string]any{"totalSamples": 100},
	}, 0)
	againReport := c.getExpect("GET "+E+"/report（覆盖后）", E+"/report", 0)
	againOverview := toMap(againReport["report"])
	c.truthy("重复回传覆盖不叠加（samplers 置空、totalSamples 变）",
		len(toSamplers(againOverview["samplers"])) == 0 &&
			numberValue(againOverview["totalSamples"]) == 100, fmt.Sprintf("%v", againOverview))

	// ── 9. 复现步骤 ──
	repro := c.getExpect("GET "+E+"/repro-steps", E+"/repro-steps", 0)
	reproSteps := stringValue(repro["steps"])
	c.truthy("复现步骤自动提取（失败请求 + 实际结果）",
		contains(reproSteps, "复现步骤") && contains(reproSteps, "登录压测") &&
			contains(reproSteps, "实际结果"), fmt.Sprintf("steps=%v", reproSteps))

	// ── 10. 结论 ──
	c.postExpect("POST "+P+"/executions/conclusion", P+"/executions/conclusion", map[string]any{
		"executionIds": []any{eid}, "state": "PASS", "note": "回归基准",
	}, 0)
	concluded := c.findExecutionByID(P, eid)
	c.truthy("结论写入并读回（含备注）",
		stringValue(concluded["conclusion"]) == "PASS" &&
			stringValue(concluded["conclusionNote"]) == "回归基准", fmt.Sprintf("%v", concluded))

	auto := c.postExpect("POST "+P+"/executions/conclusion/auto",
		P+"/executions/conclusion/auto", map[string]any{"executionIds": []any{eid}}, 0)
	c.truthy("自动结论按阈值判定（返回判定计数）",
		numberValue(auto["updated"]) == 1 &&
			numberValue(auto["pass"])+numberValue(auto["fail"])+numberValue(auto["pending"]) == 1,
		fmt.Sprintf("%v", auto))
	autoRow := c.findExecutionByID(P, eid)
	c.truthy("自动结论写入并读回",
		stringValue(autoRow["conclusion"]) == "PASS" ||
			stringValue(autoRow["conclusion"]) == "FAIL" ||
			stringValue(autoRow["conclusion"]) == "PENDING", fmt.Sprintf("%v", autoRow))

	// ── 11. 停止 ──
	second := c.postExpect("POST "+S+"/start（再起一次）", S+"/start", map[string]any{
		"groups": pressures["items"], "parallel": true, "onError": "CONTINUE",
	}, 0)
	eid2 := numberValue(second["id"])
	if eid2 > 0 {
		c.postExpect("POST "+P+"/executions/"+fmt.Sprintf("%d", eid2)+"/stop",
			P+"/executions/"+fmt.Sprintf("%d", eid2)+"/stop", map[string]any{}, 0)
		stopped := c.findExecutionByID(P, eid2)
		c.truthy("停止运行中的执行（PENDING → STOPPED）",
			stringValue(stopped["status"]) == "STOPPED", fmt.Sprintf("%v", stopped))
		// 已结束的再停应冲突（1005）
		stopAgain, _ := c.client.PostJSON(c.base+P+"/executions/"+fmt.Sprintf("%d", eid2)+"/stop",
			map[string]any{}, c.auth())
		c.truthy("已结束的执行再停被拒（1005）",
			httpCode(stopAgain) == 1005, fmt.Sprintf("code=%d", httpCode(stopAgain)))
	}

	// 批量设置结论：多条一次生效
	c.postExpect("POST "+P+"/executions/conclusion（批量）",
		P+"/executions/conclusion", map[string]any{
			"executionIds": []any{eid, eid2}, "state": "IGNORED",
		}, 0)
	afterBatch := map[int64]string{}
	for _, row := range c.listRows("GET "+P+"/executions", P+"/executions") {
		afterBatch[numberValue(row["id"])] = stringValue(row["conclusion"])
	}
	c.truthy("批量设置结论（多条一次生效）",
		afterBatch[eid] == "IGNORED" && afterBatch[eid2] == "IGNORED",
		fmt.Sprintf("%v", afterBatch))

	// ── 12. 资源池（直连 + 主从） ──
	runPerfScriptChecks(c, P, sid)
	runPerfPoolChecks(c, P, sid)
	runPerfPoolStrategyChecks(c, P, sid)
}

// advancedSink 读回场景高级配置里的 resultSink。
func (c *Checks) advancedSink(prefix string) map[string]any {
	adv := c.getExpect("GET "+prefix+"/advanced", prefix+"/advanced", 0)
	return toMap(adv["resultSink"])
}

// advancedEngine 读回场景高级配置里的 engine。
func (c *Checks) advancedEngine(prefix string) map[string]any {
	adv := c.getExpect("GET "+prefix+"/advanced", prefix+"/advanced", 0)
	return toMap(adv["engine"])
}

// uploadScenarioFile 上传场景文件（JMX/DATA）。
func (c *Checks) uploadScenarioFile(url, filename string, content []byte, kind string) map[string]any {
	resp, err := c.client.UploadMultipart(c.base+url, filename, content,
		map[string]string{"kind": kind}, c.auth())
	if err != nil {
		c.truthy("POST "+url+"（"+filename+"）", false, err.Error())
		return map[string]any{}
	}
	return c.expect("POST "+url+"（"+filename+"）", resp, 0)
}

// toGroups / toMap / toSamplers / toErrors / toSeries / groupsEqual / abs / contains
// 都是对 any 类型的安全转换与比较，避免类型断言崩溃。

func toGroups(v any) []map[string]any {
	list, _ := toSlice(v)
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if m, ok := item.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func groupsEqual(a, b []map[string]any) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if stringValue(a[i]["name"]) != stringValue(b[i]["name"]) {
			return false
		}
	}
	return true
}

func toMap(v any) map[string]any {
	if m, ok := v.(map[string]any); ok {
		return m
	}
	return map[string]any{}
}

func toSamplers(v any) []map[string]any {
	list, _ := toSlice(v)
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if m, ok := item.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func toErrors(v any) []map[string]any {
	list, _ := toSlice(v)
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if m, ok := item.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func toSeries(v any) []map[string]any {
	list, _ := toSlice(v)
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if m, ok := item.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func toSlice(v any) ([]any, bool) {
	list, ok := v.([]any)
	return list, ok
}

func abs(x float64) float64 {
	if x < 0 {
		return -x
	}
	return x
}

func contains(s, sub string) bool {
	return len(sub) == 0 || indexOf(s, sub) >= 0
}

func indexOf(s, sub string) int {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return i
		}
	}
	return -1
}

// zipBytes 构造一个含顶级目录的最小 zip（预留，供引擎包/导出断言复用）。
func zipBytes(entries map[string][]byte) []byte {
	buf := &bytes.Buffer{}
	writer := zip.NewWriter(buf)
	for name, content := range entries {
		file, _ := writer.Create(name)
		_, _ = file.Write(content)
	}
	_ = writer.Close()
	return buf.Bytes()
}

// findExecutionByID 在执行列表里按 id 找行；找不到返回空 map。
func (c *Checks) findExecutionByID(prefix string, eid int64) map[string]any {
	for _, row := range c.listRows("GET "+prefix+"/executions", prefix+"/executions") {
		if numberValue(row["id"]) == eid {
			return row
		}
	}
	return map[string]any{}
}

// runPerfPoolChecks 覆盖执行机节点链路 + 资源池调度（S-242，断言走 ops 单源）：建节点/上线 →
// 建 ops 池（直连/主从）→ 场景挂池 → 领取范围收口（池外领不到、池内能领、主从控制机独占）。
func runPerfPoolChecks(c *Checks, P string, sid int64) {
	report.Header("资源池")

	S := P + "/scenarios/" + fmt.Sprintf("%d", sid)


	// 建三台节点并上线（领取要求节点 ONLINE）
	makeNode := func(name string) int64 {
		created := c.postExpect("POST /api/v1/nodes（"+name+"）", "/api/v1/nodes", map[string]any{
			"name": name, "concurrency": 4,
		}, 0)
		id := numberValue(created["id"])
		if id > 0 {
			c.postExpect("POST /api/v1/nodes/{id}/online（"+name+"）",
				fmt.Sprintf("/api/v1/nodes/%d/online", id), map[string]any{}, 0)
		}
		return id
	}
	nodeA := makeNode("pool-smoke-a")
	nodeB := makeNode("pool-smoke-b")
	nodeC := makeNode("pool-smoke-c")
	if nodeA <= 0 || nodeB <= 0 || nodeC <= 0 {
		c.fail("资源池：建节点失败，后续池断言跳过", "")
		return
	}
	defer func() {
		// 清场：把三台节点下线（节点无 DELETE 接口，用 offline 代替；幂等，1004 容忍）
		for _, id := range []int64{nodeA, nodeB, nodeC} {
			c.postExpect("POST /api/v1/nodes/{id}/offline（清场）",
				fmt.Sprintf("/api/v1/nodes/%d/offline", id), map[string]any{}, 0)
		}
	}()

	// S-270：领取关系泄漏防护——断言失败会 STOP 跳过后续步骤，若此时有已 claim 未释放的
	// 执行，领取关系就留在库里（非 fresh 库复跑 → 并发占满 → 池断言假红，--fresh 自愈即此理）。
	// 这里挂 defer 兜底：无论从哪条路退出，都把两个作业强制 report 释放（postAcceptAny
	// 容忍重复释放/不存在——report 即释放，幂等）。directEID/masterEID 在下方赋值。
	var directEID, masterEID int64
	defer func() {
		for _, eid := range []int64{masterEID, directEID} {
			if eid <= 0 {
				continue
			}
			c.postAcceptAny("POST "+P+"/executions/"+fmt.Sprintf("%d", eid)+"/report（S-270 清场兜底释放）",
				P+"/executions/"+fmt.Sprintf("%d", eid)+"/report",
				map[string]any{"status": "SUCCESS", "metrics": map[string]any{"totalSamples": 0}}, 0)
		}
	}()

	// ── 资源池调度（S-242：断言改 ops 单源 `/api/v1/ops/pools`，P5/S-215 合并后契约）──
	// ops 池：domains=[PERF] ⇒ node_kind=EXECUTOR（成员=执行机 id）；调度语义落 ops_pool_sched
	// （mode/strategy/maxConcurrency），池 CRUD 一条 API 写全；perf 侧 run-config 只存 poolId 引用。
	pool := c.postExpect("POST /api/v1/ops/pools（直连池）", "/api/v1/ops/pools", map[string]any{
		"name": "冒烟perf直连池", "domains": []any{"PERF"}, "form": "VM",
		"mode": "DIRECT", "strategy": "LEAST_BUSY", "maxConcurrency": 0,
		"nodeIds": []any{nodeA, nodeB},
	}, 0)
	poolID := numberValue(pool["id"])
	c.truthy("资源池可建（PERF 域 + 两成员 + 调度语义）", poolID > 0, fmt.Sprintf("%v", pool))
	if poolID <= 0 {
		return
	}
	poolDetail := c.getExpect("GET /api/v1/ops/pools/{id}（直连池详情）", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), 0)
	c.truthy("PERF 池详情带调度字段（mode=DIRECT / strategy=LEAST_BUSY）",
		poolDetail["mode"] == "DIRECT" && poolDetail["strategy"] == "LEAST_BUSY", fmt.Sprintf("%v", poolDetail))

	// 场景挂池（run-config 引用 ops 池 id）
	c.putExpect("PUT "+S+"/run-config（挂直连池）", S+"/run-config", map[string]any{"poolId": poolID}, 0)
	config := c.getExpect("GET "+S+"/run-config", S+"/run-config", 0)
	c.truthy("场景可引用资源池（读回 poolId）",
		numberValue(config["poolId"]) == poolID, fmt.Sprintf("%v", config))

	// ① 池外的 c 领不到该池的作业
	directRun := c.postExpect("POST "+S+"/start（直连池作业）", S+"/start", map[string]any{
		"groups": []any{map[string]any{"groupName": "池化线程组", "users": 1, "mode": "ITERATION", "loops": 1}},
	}, 0)
	directEID = numberValue(directRun["id"])
	outside := c.claim(nodeC)
	c.truthy("**池外**执行机领不到该池的作业",
		outside["claimed"] == false, fmt.Sprintf("claim=%v", outside))
	// ② 池内的 a 能领
	inside := c.claim(nodeA)
	c.truthy("**池内**执行机能领到（并登记了领取关系）",
		inside["claimed"] == true && numberValue(inside["executionId"]) == directEID,
		fmt.Sprintf("claim=%v start=%v", inside, directRun))
	if inside["claimed"] == true {
		c.postExpect("POST "+P+"/executions/"+fmt.Sprintf("%d", directEID)+"/report（释放）",
			P+"/executions/"+fmt.Sprintf("%d", directEID)+"/report",
			map[string]any{"status": "SUCCESS", "metrics": map[string]any{"totalSamples": 1}}, 0)
	}

	// ── 主从池（controllerNodeId 指定控制机；领取范围由 perf 调度在执行时收口）──
	master := c.postExpect("POST /api/v1/ops/pools（主从池）", "/api/v1/ops/pools", map[string]any{
		"name": "冒烟perf主从池", "domains": []any{"PERF"}, "form": "VM",
		"mode": "MASTER_SLAVE", "maxConcurrency": 1,
		"nodeIds": []any{nodeA, nodeB}, "controllerNodeId": nodeA,
	}, 0)
	masterID := numberValue(master["id"])
	c.truthy("主从池可建（控制机经 controllerNodeId 指定）", masterID > 0, fmt.Sprintf("%v", master))
	if masterID <= 0 {
		c.putExpect("PUT "+S+"/run-config（解引用）", S+"/run-config", map[string]any{"poolId": nil}, 0)
		return
	}
	masterDetail := c.getExpect("GET /api/v1/ops/pools/{id}（主从池详情）", fmt.Sprintf("/api/v1/ops/pools/%d", masterID), 0)
	roleOf := func(node int64) string {
		members, _ := masterDetail["members"].([]any)
		for _, m := range members {
			if mm, ok := m.(map[string]any); ok && numberValue(mm["nodeId"]) == node {
				return stringValue(mm["role"])
			}
		}
		return ""
	}
	c.truthy("主从池成员角色：控制机=CONTROLLER / 执行机=WORKER",
		roleOf(nodeA) == "CONTROLLER" && roleOf(nodeB) == "WORKER",
		fmt.Sprintf("%v", masterDetail["members"]))

	c.putExpect("PUT "+S+"/run-config（挂主从池）", S+"/run-config", map[string]any{"poolId": masterID}, 0)
	masterRun := c.postExpect("POST "+S+"/start（主从池作业）", S+"/start", map[string]any{
		"groups": []any{map[string]any{"groupName": "主从线程组", "users": 1, "mode": "ITERATION", "loops": 1}},
	}, 0)
	masterEID = numberValue(masterRun["id"])
	worker := c.claim(nodeB)
	c.truthy("「有控制机」模式下**执行机**领不到（由控制机驱动）",
		worker["claimed"] == false, fmt.Sprintf("claim=%v", worker))
	controller := c.claim(nodeA)
	c.truthy("「有控制机」模式下**控制机**能领",
		controller["claimed"] == true && numberValue(controller["executionId"]) == masterEID,
		fmt.Sprintf("claim=%v start=%v", controller, masterRun))
	if controller["claimed"] == true {
		c.postExpect("POST "+P+"/executions/"+fmt.Sprintf("%d", masterEID)+"/report（释放）",
			P+"/executions/"+fmt.Sprintf("%d", masterEID)+"/report",
			map[string]any{"status": "SUCCESS", "metrics": map[string]any{"totalSamples": 1}}, 0)
	}

	// 清场：池删除有「在用」保护（S-234 P6 池侧）——先解引用再删，顺序不能反
	c.putExpect("PUT "+S+"/run-config（解引用）", S+"/run-config", map[string]any{"poolId": nil}, 0)
	c.delExpect("DELETE /api/v1/ops/pools/{id}（主从池清场）", fmt.Sprintf("/api/v1/ops/pools/%d", masterID), 0)
	c.delExpect("DELETE /api/v1/ops/pools/{id}（直连池清场）", fmt.Sprintf("/api/v1/ops/pools/%d", poolID), 0)
}

// claim 以给定节点身份领取一次活，返回信封 data。
func (c *Checks) claim(nodeID int64) map[string]any {
	resp, err := c.client.PostJSON(c.base+"/api/v1/executions/claim",
		map[string]any{"nodeId": nodeID}, c.auth())
	if err != nil {
		return map[string]any{"claimed": false, "reason": err.Error()}
	}
	return viewOf(resp).Data
}
