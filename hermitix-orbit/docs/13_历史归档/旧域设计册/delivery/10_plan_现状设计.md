# 10 · plan 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（13 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/plans` | plan:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/plans/iteration` | plan:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/iterations` | plan:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}` | plan:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/plans` | plan:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}` | plan:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}` | plan:delete |
| POST | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}/execute` | plan:manage |
| GET | `/api/v1/me/executions` | plan:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}/schedule` | plan:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}/hook` | plan:manage |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/plans/{id}/hook` | plan:manage |
| POST | `/api/v1/hooks/plans/{token}` | 匿名 |

## 二、表结构（6 张表）

- `test_plan`
- `plan_execution`
- `plan_schedule`
- `plan_actual`
- `plan_iteration`
- `plan_hook`

## 三、前端页面（2 页）

- `PlanDetail.tsx`
- `PlanList.tsx`
