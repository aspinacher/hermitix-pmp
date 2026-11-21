# 10 · defect 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（26 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects` | defect:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects/iteration` | defect:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/iterations` | defect:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects/statistics` | defect:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}` | defect:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/transitions` | defect:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects` | defect:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}` | defect:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}` | defect:delete |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/transition` | defect:manage |
| GET | `/api/v1/me/defects` | defect:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/links` | defect:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/links/{linkId}` | defect:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/attachments` | defect:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/attachments` | defect:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/attachments/{attachmentId}` | defect:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-defects` | defect:view:project |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-defects/{id}` | defect:view:project |
| GET | `/api/v1/defect-categories` | defect:view |
| POST | `/api/v1/defect-categories` | defect:manage |
| PUT | `/api/v1/defect-categories/{id}` | defect:manage |
| DELETE | `/api/v1/defect-categories/{id}` | defect:manage |
| GET | `/api/v1/defect-external-config` | defect:manage |
| PUT | `/api/v1/defect-external-config` | defect:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/external` | defect:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/defects/{id}/external` | defect:manage |

## 二、表结构（7 张表）

- `defect`
- `defect_transition`
- `defect_link`
- `defect_category`
- `defect_external_config`
- `defect_external`
- `defect_attachment`

## 三、前端页面（4 页）

- `DefectCategories.tsx`
- `DefectDetail.tsx`
- `DefectList.tsx`
- `DefectStatsBar.tsx`
