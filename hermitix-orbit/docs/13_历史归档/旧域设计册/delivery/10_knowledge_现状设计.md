# 10 · knowledge 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（6 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/knowledge` | knowledge:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/knowledge` | knowledge:create |
| GET | `/api/v1/projects/{projectSlug}/{workType}/knowledge/{id}` | knowledge:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/knowledge/{id}` | knowledge:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/knowledge/{id}` | knowledge:delete |
| POST | `/api/v1/projects/{projectSlug}/{workType}/knowledge/{id}/like` | knowledge:view |

## 二、表结构（2 张表）

- `knowledge_entry`
- `knowledge_like`

## 三、前端页面（1 页）

- `KnowledgeBoard.tsx`
