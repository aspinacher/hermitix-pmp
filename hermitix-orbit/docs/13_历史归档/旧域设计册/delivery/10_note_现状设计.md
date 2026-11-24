# 10 · note 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（13 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/me/notes` | note:view |
| POST | `/api/v1/me/notes` | note:create |
| POST | `/api/v1/me/notes/batch-delete` | note:delete |
| PUT | `/api/v1/me/notes/{id}` | note:edit |
| DELETE | `/api/v1/me/notes` | note:delete |
| DELETE | `/api/v1/me/notes/{id}` | note:delete |
| PUT | `/api/v1/me/notes/{id}/box` | note:edit |
| PUT | `/api/v1/me/notes/{id}/tag` | note:edit |
| POST | `/api/v1/me/notes/{id}/restore` | 登录 |
| GET | `/api/v1/me/note-canvases` | 登录 |
| POST | `/api/v1/me/note-canvases` | 登录 |
| PUT | `/api/v1/me/note-canvases/{id}` | 登录 |
| DELETE | `/api/v1/me/note-canvases/{id}` | 登录 |

## 二、表结构（6 张表）

- `note`
- `note_pos`
- `note_tag`
- `note_canvas`
- `note_note_canvas`
- `note_deleted`

## 三、前端页面（0 页）

- （无独立前端页）
