package tasks

import (
	"fmt"
	"time"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// runPerfPoolStrategyChecks 资源池策略行为与节点生命周期（T-23 片 C，由 Python smoke_pools.py
// 按现行 ops 单源契约重写）：三策略真正落到领取上（非只落库展示）+ 心跳上报 + 离线置 FAILED 释放。
// 自备两台节点 + 自建池，退出时统一清场（offline 幂等 / report 即释放）。
func runPerfPoolStrategyChecks(c *Checks, P string, sid int64) {
	report.Header("资源池策略与离线（T-23 片 C）")
	S := P + "/scenarios/" + fmt.Sprintf("%d", sid)

	makeNode := func(name string) int64 {
		// 幂等：先按名找（上次运行的残留节点复用），找不到再建
		for _, row := range c.expectList("GET /api/v1/nodes（找 "+name+"）", c.get("/api/v1/nodes"), 0) {
			if stringValue(row["name"]) == name {
				id := numberValue(row["id"])
				// S-305 修法 B：复用走 register 而非 online——online 只改 status
				// （nodeStatuses.update），不归零 running_tasks；残留计数会累积到
				// 「并发已满（4/4）」假红。register 语义＝上线+归零计数+刷心跳。
				addr := stringValue(row["address"])
				if addr == "" {
					addr = "smoke-reuse"
				}
				c.postAcceptAny("POST /api/v1/nodes/register（"+name+"）",
					"/api/v1/nodes/register", map[string]any{"name": name, "address": addr}, 0)
				return id
			}
		}
		created := c.postExpect("POST /api/v1/nodes（"+name+"）", "/api/v1/nodes", map[string]any{
			"name": name, "concurrency": 4}, 0)
		id := numberValue(created["id"])
		if id > 0 {
			c.postExpect("POST /api/v1/nodes/{id}/online（"+name+"）",
				fmt.Sprintf("/api/v1/nodes/%d/online", id), map[string]any{}, 0)
		}
		return id
	}
	// 幂等：清掉上一轮残留的冒烟池（同名 1005 根因），顺带解绑节点
	for _, row := range c.expectList("GET /api/v1/ops/pools（清残留）", c.get("/api/v1/ops/pools"), 0) {
		if name := stringValue(row["name"]); strings.HasPrefix(name, "冒烟轮询池") || strings.HasPrefix(name, "冒烟最闲池") ||
			strings.HasPrefix(name, "冒烟独占池") || strings.HasPrefix(name, "冒烟离线释放池") {
			_ = c.del(fmt.Sprintf("/api/v1/ops/pools/%d", numberValue(row["id"])))
		}
	}

	nodeA := makeNode("pool-strategy-a")
	nodeB := makeNode("pool-strategy-b")
	if nodeA <= 0 || nodeB <= 0 {
		c.fail("策略片：建节点失败，后续断言跳过", "")
		return
	}
	var claimedEIDs []int64
	var createdPoolIDs []int64
	defer func() {
		for _, eid := range claimedEIDs {
			if eid <= 0 {
				continue
			}
			c.postAcceptAny("POST（片 C 清场释放）", fmt.Sprintf("%s/executions/%d/report", P, eid),
				map[string]any{"status": "SUCCESS", "metrics": map[string]any{"totalSamples": 0}}, 0)
		}
			// 删自建池（run-config 已解绑；解绑在前，删除在后）
			_ = c.put(S+"/run-config", map[string]any{"poolId": nil})
		for _, pid := range createdPoolIDs {
			if pid > 0 {
				_ = c.del(fmt.Sprintf("/api/v1/ops/pools/%d", pid))
			}
		}
			for _, id := range []int64{nodeA, nodeB} {
				c.postAcceptAny("POST /api/v1/nodes/{id}/offline（片 C 清场）",
				fmt.Sprintf("/api/v1/nodes/%d/offline", id), map[string]any{}, 0)
		}
	}()

	// 心跳资源上报（V2-3）：值按比例 0-1 存、列表读回
	hb := makeNode("pool-strategy-hb")
	if hb > 0 {
		c.postExpect("POST /api/v1/nodes/{id}/heartbeat", fmt.Sprintf("/api/v1/nodes/%d/heartbeat", hb),
			map[string]any{"cpuUsage": 0.42, "memoryUsage": 0.66, "runningTasks": 1}, 0)
		nodes := c.expectList("GET /api/v1/nodes（心跳读回）", c.get("/api/v1/nodes"), 0)
		hbHit, cpuOK, memOK := false, false, false
		for _, row := range nodes {
			if numberValue(row["id"]) == hb {
				hbHit = true
				if n, ok := row["cpuUsage"].(float64); ok && abs(n-0.42) < 1e-6 {
					cpuOK = true
				}
				if n, ok := row["memoryUsage"].(float64); ok && abs(n-0.66) < 1e-6 {
					memOK = true
				}
			}
		}
		c.truthy("执行机心跳上报 CPU / 内存使用率（列表读回 0-1 比例）", hbHit && cpuOK && memOK,
			fmt.Sprintf("hit=%v cpu=%v mem=%v", hbHit, cpuOK, memOK))
	}

	drainStalePerfExecutions(c)	// 线程组名（start 用）：从压力配置取
	groupName := "线程组"
	if pressures := c.expectList("压力配置（片 C 取线程组名）", c.get(S+"/group-pressures"), 0); len(pressures) > 0 {
		if gn := stringValue(pressures[0]["groupName"]); gn != "" {
			groupName = gn
		}
	}
	startOne := func(label string) int64 {
		started := c.postExpect("POST start（"+label+"）", S+"/start", map[string]any{
			"groups": []any{map[string]any{"groupName": groupName, "users": 5, "mode": "DURATION",
				"durationSec": 60, "onError": "CONTINUE"}}, "parallel": true, "onError": "CONTINUE"}, 0)
		return numberValue(started["id"])
	}
	claimAndTrack := func(nodeID int64) map[string]any {
		cl := c.claim(nodeID)
		if eid := numberValue(cl["executionId"]); eid > 0 {
			claimedEIDs = append(claimedEIDs, eid)
		}
		return cl
	}

	// 三策略：池的 strategy 经「平台裁决」落到领取上——不是只落库展示（V2-7）
	strategyCase := func(name, strategy string, check func(a1, a2, b1 map[string]any) bool, detail string) {
		// S-260 教训：非 fresh 复跑不撞同名——池名带纳秒后缀
		name = fmt.Sprintf("%s-%d", name, time.Now().UnixNano())
		pool := c.postExpect("POST /api/v1/ops/pools（"+name+"）", "/api/v1/ops/pools", map[string]any{
			"name": name, "domains": []any{"PERF"}, "form": "VM",
			"mode": "DIRECT", "strategy": strategy, "maxConcurrency": 0,
			"nodeIds": []any{nodeA, nodeB}}, 0)
		poolID := numberValue(pool["id"])
		createdPoolIDs = append(createdPoolIDs, poolID)
		if poolID <= 0 {
			c.fail("策略池建失败："+name, fmt.Sprintf("%v", pool))
			return
		}
		c.putExpect("PUT run-config（"+name+"）", S+"/run-config", map[string]any{"poolId": poolID}, 0)
		e1 := startOne(name + "-1")
		a1 := claimAndTrack(nodeA)
		e2 := startOne(name + "-2")
		a2 := claimAndTrack(nodeA)
		b1 := claimAndTrack(nodeB)
		c.truthy("分配策略 "+strategy+"："+detail, e1 > 0 && e2 > 0 && check(a1, a2, b1),
			fmt.Sprintf("a1=%v a2=%v b1=%v", a1, a2, b1))
		// 策略间释放（report 即释放）——否则 EXCLUSIVE 会把上一轮的占用当成「别的成员在跑」
		for _, cl := range []map[string]any{a1, a2, b1} {
			if eid := numberValue(cl["executionId"]); eid > 0 {
				c.postAcceptAny("POST（策略间释放）", fmt.Sprintf("%s/executions/%d/report", P, eid),
					map[string]any{"status": "SUCCESS", "metrics": map[string]any{"totalSamples": 0}}, 0)
			}
		}
	}
	strategyCase("冒烟轮询池", "ROUND_ROBIN", func(a1, a2, b1 map[string]any) bool {
		return truthyBool(a1["claimed"]) && !truthyBool(a2["claimed"]) && truthyBool(b1["claimed"])
	}, "a 取走后轮到 b；a 连领被拒")
	strategyCase("冒烟最闲池", "LEAST_BUSY", func(a1, a2, b1 map[string]any) bool {
		return truthyBool(a1["claimed"]) && !truthyBool(a2["claimed"]) && truthyBool(b1["claimed"])
	}, "a 忙时新活给空闲的 b；a 再领被拒")
	strategyCase("冒烟独占池", "EXCLUSIVE", func(a1, a2, b1 map[string]any) bool {
		return truthyBool(a1["claimed"]) && !truthyBool(b1["claimed"]) && truthyBool(a2["claimed"])
	}, "同一时刻只让一台占；本机可继续")

	// 节点离线 → 其持有的执行置 FAILED 并释放
	offNode := makeNode("pool-strategy-off")
	if offNode > 0 {
		offPool := c.postExpect("POST /api/v1/ops/pools（离线释放池）", "/api/v1/ops/pools", map[string]any{
				"name": fmt.Sprintf("冒烟离线释放池-%d", time.Now().UnixNano()), "domains": []any{"PERF"}, "form": "VM",
				"mode": "DIRECT", "strategy": "LEAST_BUSY", "maxConcurrency": 0,
				"nodeIds": []any{offNode}}, 0)
		if poolID := numberValue(offPool["id"]); poolID > 0 {
			createdPoolIDs = append(createdPoolIDs, poolID)
			c.putExpect("PUT run-config（离线释放池）", S+"/run-config", map[string]any{"poolId": poolID}, 0)
			startOne("离线-1")
			off := claimAndTrack(offNode)
			c.postExpect("POST /api/v1/nodes/{id}/offline（触发释放）",
				fmt.Sprintf("/api/v1/nodes/%d/offline", offNode), map[string]any{}, 0)
			rows := c.expectList("执行列表（离线后）", c.get(P+"/executions"), 0)
			failedHit := false
			for _, row := range rows {
				if numberValue(row["id"]) == numberValue(off["executionId"]) && stringValue(row["status"]) == "FAILED" {
					failedHit = true
				}
			}
			c.truthy("节点离线 → 其持有的执行置 FAILED 并释放", failedHit, fmt.Sprintf("%v", off))
		}
	}
}
// drainStalePerfExecutions（S-270 族，全局）：排空性能域历史遗留的 PENDING/RUNNING 执行——
// 上轮中断残留会占着节点并发（并发已满假红）并拦住节点/池删除（正在使用）。report 即释放，幂等。
func drainStalePerfExecutions(c *Checks) {
	P := c.workspaceP()
	// best-effort：项目/接口未就绪（fresh 首跑）就跳过——排空不是前置条件
	httpResp := c.get(P + "/executions")
	if httpResp.StatusCode != 200 {
		return
	}
	for _, row := range c.listRows("GET 执行（排空历史）", P+"/executions") {
		st := stringValue(row["status"])
		if st != "PENDING" && st != "RUNNING" {
			continue
		}
		c.postAcceptAny("POST report（排空历史执行 "+st+"）",
			P+"/executions/"+fmt.Sprintf("%d", numberValue(row["id"]))+"/report",
			map[string]any{"status": "FAILED", "metrics": map[string]any{"totalSamples": 0}}, 0)
	}
}
