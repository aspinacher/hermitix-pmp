# 10 · dataset 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（9 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/datasets` | dataset:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/datasets` | dataset:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}` | dataset:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}` | dataset:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}` | dataset:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}/import` | dataset:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}/claim` | dataset:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}/release` | dataset:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/datasets/{id}/content` | dataset:view |

## 二、表结构（1 张表）

- `dataset`

## 三、前端页面（1 页）

- `DatasetList.tsx`
