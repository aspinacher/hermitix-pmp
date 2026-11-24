# 10 · policy 现状设计（kernel 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（11 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/policies` | policy:view |
| POST | `/api/v1/policies` | policy:manage |
| PUT | `/api/v1/policies/{id}` | policy:manage |
| DELETE | `/api/v1/policies/{id}` | policy:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/policies` | policy:view |
| GET | `/api/v1/policies/{profileId}/rules` | policy:view |
| POST | `/api/v1/policies/{profileId}/rules` | policy:manage |
| PUT | `/api/v1/policies/{profileId}/rules/{ruleId}` | policy:manage |
| DELETE | `/api/v1/policies/{profileId}/rules/{ruleId}` | policy:manage |
| GET | `/api/v1/policies/violations` | policy:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/policies/violations` | policy:view |

## 二、表结构（3 张表）

- `pm_policy_profile`
- `pm_policy_rule`
- `pm_policy_violation`

## 三、前端页面（3 页）

- `PolicyList.tsx`
- `PolicyRules.tsx`
- `PolicyViolations.tsx`
