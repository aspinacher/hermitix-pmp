# 10 · chaos 现状设计（quality 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（11 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/chaos` | chaos:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/chaos-scenarios` | chaos:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/chaos-scenarios` | chaos:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/chaos-scenarios/{id}` | chaos:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/chaos-scenarios/{id}` | chaos:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/chaos-scenarios/{id}` | chaos:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/chaos-fault-templates` | chaos:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/chaos-fault-templates` | chaos:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/chaos-fault-templates/{id}` | chaos:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/chaos-fault-templates/{id}` | chaos:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/chaos-fault-templates/{id}` | chaos:manage |

## 二、表结构（3 张表）

- `chaos_scenario`
- `chaos_scenario_target`
- `chaos_fault_template`

## 三、前端页面（3 页）

- `Chaos.tsx`
- `ChaosFaultTemplates.tsx`
- `ChaosScenes.tsx`
