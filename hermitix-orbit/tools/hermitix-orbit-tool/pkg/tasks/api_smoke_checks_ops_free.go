package tasks

import (
	"fmt"

	"hermitix-orbit/tool/pkg/report"
)

// runOpsFreeStepChecks（S-277 P0）：自由脚本步骤——无 actionId，step.language 声明语言，
// 动作库是模板不是白名单（步骤的命令不要求来自动作库）。
func runOpsFreeStepChecks(c *Checks, localID int64) {
	if localID <= 0 {
		return
	}
	report.Header("自由脚本步骤（S-277 P0）")
	// 解释器注册表是数据（S-227，GET 时补种内置五类）——先用一次 GET 把种子就位，
	// 否则 fresh 库上 BASH 未配置（自由步骤跑在空表上）。
	interpreters := c.expectList("GET /api/v1/ops/interpreters（解释器种子就位）", c.get("/api/v1/ops/interpreters"), 0)
	luaHit := false
	for _, row := range interpreters {
		if stringValue(row["code"]) == "LUA" {
			luaHit = true
		}
	}
	c.truthy("解释器目录含 LUA（S-277 P1：加一种解释器只加一行数据）", luaHit, fmt.Sprintf("共 %d 种", len(interpreters)))
	pipeline := c.postExpect("POST /ops/resources/pipelines（自由脚本步骤）", "/api/v1/ops/resources/pipelines", map[string]any{
		"name": "冒烟自由脚本编排", "spec": map[string]any{"steps": []any{
			map[string]any{"seq": 1, "nodeId": localID, "language": "BASH",
				"command": "echo smoke-free-8271", "timeoutSec": 30}}},
	}, 0)
	freeID := numberValue(pipeline["id"])
	if freeID <= 0 {
		c.truthy("自由脚本步骤编排可建（无 actionId）", false, fmt.Sprintf("%v", pipeline))
		return
	}
	defer func() {
		_ = c.del("/api/v1/ops/resources/pipelines/冒烟自由脚本编排")
	}()
	run := c.postExpect("POST run（自由脚本编排）", fmt.Sprintf("/api/v1/ops/pipelines/%d/run", freeID), map[string]any{}, 0)
	runID := numberValue(run["runId"])
	if runID <= 0 {
		c.truthy("自由脚本编排可执行", false, fmt.Sprintf("%v", run))
		return
	}
	detail := c.getExpect("GET run（自由脚本）", fmt.Sprintf("/api/v1/ops/runs/%d", runID), 0)
	results := stepsOf(detail["results"])
	ok, outputHit := false, false
	for _, step := range results {
		if stringValue(step["status"]) == "SUCCESS" {
			ok = true
		}
		if contains(stringValue(step["output"]), "smoke-free-8271") {
			outputHit = true
		}
	}
	c.truthy("自由 bash 步骤执行成功（LOCAL）", ok && outputHit,
		fmt.Sprintf("ok=%v outputHit=%v results=%v", ok, outputHit, detail["results"]))
}