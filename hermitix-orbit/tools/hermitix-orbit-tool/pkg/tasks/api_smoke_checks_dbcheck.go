package tasks

import "fmt"

// dbCheckFound：S-15「数据库落表校验」——「响应回了 id 的行确实在库里」（防写接口**静默失败**：
// 接口回成功、库里没行，业务读接口的断言再全也是假绿）。走内核受控只读口
// /api/v1/system/db-check/{table}/{id}（adminOnly + 表白名单；裁决 2026-10-30 §10 /
// 2026-11-06 内核边界——不为冒烟工具链引 sqlite 驱动直连库）。
// table 限裁决的 4 张：test_case / defect / perf_scenario / perf_execution。
// id<=0 说明上游创建断言已报失败，这里静默跳过——不叠加失败项。
func (c *Checks) dbCheckFound(label, table string, id int64) {
	if id <= 0 {
		return
	}
	data := c.getExpect(label+"(落表校验)", fmt.Sprintf("/api/v1/system/db-check/%s/%d", table, id), 0)
	found, ok := data["found"].(bool)
	c.truthy(label+" 落表校验（行在库里）", ok && found,
		fmt.Sprintf("表=%s id=%d data=%s", table, id, truncate(fmt.Sprintf("%v", data), 160)))
}
