package tasks

import (
	"encoding/base64"
	"fmt"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// runDatasetChecks 覆盖测试数据集（S-220 MVP）：登记 → 列表 → CSV 导入（**强制脱敏**）→
// 下载内容不含明文敏感值且含掩码形 → 空内容 1001 → 删除清场。
//
// 脱敏是 S-220 的红线（16 册 §四纪律 1：生产数据未脱敏不入库）——冒烟拿「手机号」列喂
// 真值（13800138000），断言下载内容里**再也找不到明文**、且出现掩码形 138****8000
// （DatasetCsv.sanitize：手机号留前 3 后 4）——单向「不含」断言会把「导入失败内容为空」
// 也放绿，双向才钉得住。
func runDatasetChecks(c *Checks) {
	report.Header("测试数据集")

	// 项目自足：`--only dataset` 时 infra 批次不在，而冒烟的启动清场会把 fixtures 项目软删
	// （释放 slug 唯一键）——不在就照 infra 的 fixtures 重建（系统 + 项目，探活后才建不撞 1005）。
	slug := c.entity("workspace.projectSlug")
	systems := c.expectList("GET 系统（dataset 批次探活）", c.get("/api/v1/systems"), 0)
	hasSystem := findWhere(systems, func(row map[string]any) bool {
		return stringValue(row["code"]) == c.entity("workspace.systemCode")
	}) != nil
	if !hasSystem {
		c.postExpect("POST /api/v1/systems（dataset 批次自建）", "/api/v1/systems", map[string]any{
			"name": c.entity("workspace.systemName"), "code": c.entity("workspace.systemCode"),
		}, 0)
	}
	if viewOf(c.get("/api/v1/projects/"+slug)).Code != 0 {
		c.postExpect("POST /api/v1/projects（dataset 批次自建）", "/api/v1/projects", map[string]any{
			"name": c.entity("workspace.projectName"), "slug": slug, "systemCode": c.entity("workspace.systemCode"),
			"visibility": c.entity("workspace.visibility"), "description": c.entity("workspace.description"),
		}, 0)
	}
	D := "/api/v1/projects/" + slug + "/" + c.entity("workspace.aliasF") + "/datasets"

	// 清旧（数据集名有唯一键：项目 × 类型内不重名）
	for _, row := range c.expectList("GET 数据集（清旧）", c.get(D), 0) {
		if stringValue(row["name"]) == "冒烟数据集" {
			c.delExpect("DELETE 旧同名数据集", fmt.Sprintf("%s/%d", D, numberValue(row["id"])), 0)
		}
	}

	created := c.postExpect("POST 数据集（登记）", D, map[string]any{
		"name": "冒烟数据集", "description": "api_smoke 自建自删",
	}, 0)
	dsID := numberValue(created["id"])
	c.truthy("数据集可登记（返回 id）", dsID > 0, fmt.Sprintf("%v", created))
	if dsID <= 0 {
		return
	}

	list := c.expectList("GET 数据集（列表）", c.get(D), 0)
	hit := findWhere(list, func(row map[string]any) bool { return numberValue(row["id"]) == dsID }) != nil
	c.truthy("列表含刚登记的数据集", hit, fmt.Sprintf("共 %d 行", len(list)))

	const csv = "username,手机号\nalice,13800138000\nbob,13900139000"
	imp := c.postExpect("POST 数据集导入（强制脱敏）", fmt.Sprintf("%s/%d/import", D, dsID),
		map[string]any{"content": base64.StdEncoding.EncodeToString([]byte(csv))}, 0)
	c.truthy("导入回 rowCount=2 且 sanitized=true",
		numberValue(imp["rowCount"]) == 2 && imp["sanitized"] == true, fmt.Sprintf("%v", imp))

	status, raw, err := c.client.GetRaw(fmt.Sprintf("%s/%d/content", D, dsID), c.auth())
	c.truthy("下载内容脱敏生效：无明文手机号、含掩码形 138****8000",
		err == nil && status == 200 &&
			!strings.Contains(raw, "13800138000") && !strings.Contains(raw, "13900139000") &&
			strings.Contains(raw, "138****8000"),
		fmt.Sprintf("status=%d len=%d", status, len(raw)))

	c.postExpect("POST 数据集导入（空内容）→1001", fmt.Sprintf("%s/%d/import", D, dsID),
		map[string]any{"content": ""}, 1001)

	c.delExpect("DELETE 数据集（清场）", fmt.Sprintf("%s/%d", D, dsID), 0)
}
