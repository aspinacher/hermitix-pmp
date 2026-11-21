# 10 · testcase 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（5 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/cases` | case:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/cases/{id}` | case:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/cases` | case:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/cases/{id}` | case:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/cases/{id}` | case:delete |

## 二、表结构（1 张表）

- `test_case`

## 三、前端页面（2 页）

- `CaseDetail.tsx`
- `CaseList.tsx`
