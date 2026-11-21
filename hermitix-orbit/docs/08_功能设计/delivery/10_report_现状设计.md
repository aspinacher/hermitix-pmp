# 10 · report 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（4 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/reports` | report:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/reports/{id}` | report:view |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/reports/{id}` | report:delete |
| POST | `/api/v1/projects/{projectSlug}/{workType}/reports/{id}/archive` | report:manage |

## 二、表结构（3 张表）

- `report`
- `report_case_result`
- `report_ext`

## 三、前端页面（2 页）

- `ReportDetail.tsx`
- `ReportList.tsx`
