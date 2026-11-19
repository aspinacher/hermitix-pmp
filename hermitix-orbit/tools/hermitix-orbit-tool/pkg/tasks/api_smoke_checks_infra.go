package tasks

import (
	"fmt"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// api-smoke 的业务断言，分批迁移（对齐 api_smoke_body.py + 19 个 smoke_* 模块）：
//
// 第一批（本文件）：基建链路——平台级列表、系统信息、可观测端点、建系统/项目、
//                     拿到 F/P 两个工作空间前缀。这一段跑通即证明框架可用。
// 后续批次：缺陷、看板、文档、运维中心、性能、通知、SSO、RBAC、插件市场…逐个填。

// runAPISmokeChecks 入口：按顺序跑各批次。
// 顺序有讲究：插件市场放最后（安装会触发插件热加载）；
// 第五批（文档 / 计划 hook）需要一个计划，故在第四批后建。
func runAPISmokeChecks(c *Checks) {
	runInfraChecks(c)
	runBusinessChecks(c)
	runAuthChecks(c)
	runPlatformChecks(c)
	runPerfChecks(c)

	plan := c.postExpect("POST "+c.workspaceF()+"/plans", c.workspaceF()+"/plans", map[string]any{
		"name": c.entity("plan.name"), "environment": c.entity("plan.environment"),
		"description": c.entity("plan.description"), "caseIds": []any{},
	}, 0)
	planID := numberValue(plan["id"])
	c.truthy("测试计划可新建", planID > 0, fmt.Sprintf("%v", plan))
	if planID > 0 {
		runWorkspaceChecks(c, planID)
	}
	runRealtimeChecks(c)
	runOpsChecks(c)
	runWallChecks(c)
	runEnginePackChecks(c)
}

// infraContext 是后续批次共用的上下文（系统/项目建好后各处都要用）。
type infraContext struct {
	systemCode  string
	projectSlug string
	functional  string // /api/v1/projects/{slug}/functional
	performance string // /api/v1/projects/{slug}/performance
}

func runInfraChecks(c *Checks) {
	report.Header("平台级接口")

	// 平台级列表接口：登录即可
	for _, path := range []string{
		"/api/v1/projects", "/api/v1/nodes", "/api/v1/notification-channels",
		"/api/v1/users", "/api/v1/roles", "/api/v1/audit-logs",
	} {
		c.getExpect("GET "+path, path, 0)
	}

	// 可观测：指标端点给 Prometheus 抓——匿名放行、不套 JSON 信封
	report.Header("可观测")
	code, body, err := c.client.GetRaw(c.base+"/api/v1/system/metrics", nil)
	c.truthy("指标端点：Prometheus 文本格式且匿名可抓",
		err == nil && code == 200 && strings.Contains(body, "hermitixorbit_up 1") && strings.Contains(body, "hermitixorbit_jvm_memory_bytes"),
		fmt.Sprintf("HTTP %d", code))

	grafana := c.getExpect("GET /api/v1/system/grafana", "/api/v1/system/grafana", 0)
	c.truthy("Grafana 配置：默认未启用，给出看板 uid 与面板 id 表",
		grafana["enabled"] == false && grafana["dashboard"] == "hermitix-orbit-overview",
		fmt.Sprintf("%v", grafana))

	// 建被测系统 + 项目：业务接口都要工作空间前缀
	report.Header("工作空间")
	systemCode := c.entity("workspace.systemCode")
	system := c.postExpect("POST /api/v1/systems", "/api/v1/systems", map[string]any{
		"name": c.entity("workspace.systemName"), "code": systemCode,
	}, 0)
	_ = system

	projectSlug := c.entity("workspace.projectSlug")
	project := c.postExpect("POST /api/v1/projects", "/api/v1/projects", map[string]any{
		"name": c.entity("workspace.projectName"), "slug": projectSlug, "systemCode": systemCode,
		"visibility": c.entity("workspace.visibility"), "description": c.entity("workspace.description"),
	}, 0)
	c.truthy("项目创建后 slug 一致", project["slug"] == projectSlug, fmt.Sprintf("%v", project))

	detail := c.getExpect("GET /api/v1/projects/"+projectSlug, "/api/v1/projects/"+projectSlug, 0)
	c.truthy("项目详情可读（解析器把 slug 注入上下文）",
		detail["name"] == c.entity("workspace.projectName"), fmt.Sprintf("%v", detail))

	// 插件路由探针：URL 第三段是已知工作类型 → workType 被注入（用 demo/echo 已不存在，
	// 改用-workType 段可见的工作空间列表接口验证）
	functional := "/api/v1/projects/" + projectSlug + "/" + c.entity("workspace.aliasF")
	c.getExpect("GET "+functional+"/chaos", functional+"/chaos", 0)
}
