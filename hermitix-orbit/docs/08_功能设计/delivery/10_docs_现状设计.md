# 10 · docs 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（18 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/docs` | doc:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/docs/tree` | doc:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/docs` | doc:create |
| GET | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}` | doc:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}` | doc:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}` | doc:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-docs/tree` | doc:view:project |
| GET | `/api/v1/me/docs/tree` | doc:view |
| POST | `/api/v1/me/docs` | doc:create |
| GET | `/api/v1/me/docs/{id}` | doc:view |
| PUT | `/api/v1/me/docs/{id}` | doc:edit |
| DELETE | `/api/v1/me/docs/{id}` | doc:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}/share` | doc:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}/share` | doc:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}/share` | doc:manage |
| GET | `/api/v1/public/docs/{token}` | 匿名 |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/docs/{id}/move` | doc:manage |
| PUT | `/api/v1/me/docs/{id}/move` | 登录 |

## 二、表结构（7 张表）

- `doc_document`
- `doc_node`
- `doc_personal`
- `doc_scope`
- `doc_folder`
- `doc_meta`
- `doc_share`

## 三、前端页面（3 页）

- `DocBody.tsx`
- `DocShare.tsx`
- `DocWorkspace.tsx`
