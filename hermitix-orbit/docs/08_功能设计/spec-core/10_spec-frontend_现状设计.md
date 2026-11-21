# 10 · spec-frontend 现状设计（spec-core 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（5 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/fecases` | fecase:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/fecases/{id}` | fecase:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/fecases` | fecase:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/fecases/{id}` | fecase:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/fecases/{id}` | fecase:delete |

## 二、表结构（1 张表）

- `fe_case`

## 三、前端页面（1 页）

- `FeCaseList.tsx`
