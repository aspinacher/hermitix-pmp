# 10 · spec-security 现状设计（spec-core 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（5 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/seccases` | seccase:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/seccases/{id}` | seccase:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/seccases` | seccase:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/seccases/{id}` | seccase:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/seccases/{id}` | seccase:delete |

## 二、表结构（1 张表）

- `sec_case`

## 三、前端页面（1 页）

- `SecCaseList.tsx`
