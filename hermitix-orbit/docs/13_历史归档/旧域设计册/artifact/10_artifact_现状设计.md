# 10 · artifact 现状设计（artifact 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（11 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/artifacts` | artifact:view |
| POST | `/api/v1/artifacts` | artifact:manage:platform |
| GET | `/api/v1/artifacts/categories` | artifact:view |
| GET | `/api/v1/artifact-categories` | artifact:view |
| POST | `/api/v1/artifact-categories` | artifact:manage:platform |
| DELETE | `/api/v1/artifact-categories/{id}` | artifact:manage:platform |
| GET | `/api/v1/artifacts/{id}/download` | artifact:view |
| GET | `/api/v1/artifacts/{id}` | artifact:view |
| GET | `/api/v1/artifacts/{id}/usages` | artifact:view |
| DELETE | `/api/v1/artifacts/{id}` | artifact:manage:platform |
| GET | `/api/v1/public/library/{token}` | 匿名 |

## 二、表结构（2 张表）

- `artifact`
- `artifact_category`

## 三、前端页面（3 页）

- `ArtifactCategories.tsx`
- `ArtifactCategoryModal.tsx`
- `Artifacts.tsx`
