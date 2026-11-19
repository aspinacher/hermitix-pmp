---
name: hermitix-orbit-list-endpoint-shape
description: "列表接口形状不统一（users 回 {list,total}、ops/mock 回裸数组）+ 行内字段名取决于 SQL 别名（无全局 camelCase）——取数前先确认实际形状与字段名"
metadata: 
  node_type: memory
  type: project
  originSessionId: 934849cc-9f94-43ba-a1ae-bcff3c372d83
  modified: 2026-11-05T19:55:28.742Z
---

**平台「列表接口」的 `data` 形状并不统一，前端取数前必须确认该接口的实际形状：**

- 有的回 **`{list, total}`**（分页型，如 `GET /api/v1/users`）；
- 有的回**裸数组**（如 `GET /api/v1/ops/{nodes,actions,pipelines,pools}`、`GET /api/v1/mock-instances`）。

**`http.get<T>`（`app/frontend/src/api/http.ts`）只解 `Result` 信封、返回 `envelope.data` 原样，
不把数组包成 `{list,total}`、也不把 `{list,total}` 抹平。**

**Why（S-99 实例，2026-10-26 坐实）**：运维中心三页（`OpsPipelines`/`OpsActions`/`OpsResources`）按
`PageData<T>.list` 取数（`data?.list ?? []`），而这三个列表接口**回的是裸数组** → `data.list` 恒 `undefined`
→ **整页表格恒 0 行**（明明有数据）。容器实测三页表格 0 行、「暂无数据」。

**How to apply**：
- 写/改前端列表页前，**先看该接口 handler 的 `ctx.ok(...)` 回的是数组还是 `{list,total}`**——别照抄别处的取法。
- 裸数组：`http.get<T[]>(url)` + `data ?? []`；分页：`http.get<PageData<T>>(url)` + `d?.list ?? []`。
- 一般化：**「同名同用途的接口」未必同形状**；契约靠读实现，不靠记忆里的模板。

**字段名也不统一（同一族坑，2026-11-06 S-196 坐实）**：行内字段名取决于该接口 SQL 有没有**别名**，
**不是全局 camelCase**。数据层（`DataAccess`）与 Jackson 都**没有** `snake_case → camelCase` 转换——
SQL 写 `select project_id, work_type`，前端就得取 `row.project_id`；有些页的 SQL 会自家别名成 `projectId`。
**Why**：policy 的 `kernel.policyProfile.list` 就是裸 `project_id`/`work_type`，而页面列按 `projectId` 取
→ 「项目 / 工作类型」两列**恒显示 `-`**（静默、不报错，最难查）。
**How to apply**：写页面列 / 表单前，**读该接口实际 SQL 的 select 列表**定字段名；不确定就 `row.doc_url ?? row.docUrl` 双取。

关联：[[hermitix-orbit-plugin-system]]、[[hermitix-orbit-static-asset-staleness]]。
