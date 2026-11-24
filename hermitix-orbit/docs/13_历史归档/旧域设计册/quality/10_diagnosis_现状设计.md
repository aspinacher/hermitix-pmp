# 10 · diagnosis 现状设计（quality 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（13 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/diag-cases` | diag:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/diag-cases` | diag:create |
| GET | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}` | diag:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}` | diag:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}` | diag:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}/clues` | diag:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}/clues` | diag:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}/clues/{clueId}` | diag:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/diag-cases/{id}/analysis` | diag:view |
| GET | `/api/v1/diag-rules` | diag:view |
| POST | `/api/v1/diag-rules` | diag:create |
| PUT | `/api/v1/diag-rules/{id}` | diag:edit |
| DELETE | `/api/v1/diag-rules/{id}` | diag:delete |

## 二、表结构（3 张表）

- `diag_case`
- `diag_clue`
- `diag_rule`

## 三、前端页面（2 页）

- `DiagBoard.tsx`
- `DiagRulesModal.tsx`
