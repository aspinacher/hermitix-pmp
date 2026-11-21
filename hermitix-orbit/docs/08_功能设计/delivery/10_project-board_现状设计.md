# 10 · project-board 现状设计（delivery 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（84 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/meetings` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/meetings` | meeting:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/meetings/{id}` | meeting:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/meetings/{id}` | meeting:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/meetings/{id}/minutes` | board:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/meetings/{id}/minutes` | meeting:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/board` | board:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/board/stream` | board:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/lanes` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/lanes` | project:configure |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/lanes` | project:configure |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/lanes/{laneId}` | project:configure |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/lanes/{laneId}` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/todos` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/todos` | todo:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}` | todo:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}` | todo:delete |
| PATCH | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/move` | todo:move |
| GET | `/api/v1/me/todos` | board:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/members` | board:view |
| PATCH | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/archive` | todo:archive |
| GET | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/comments` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/comments` | todo:comment |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/comments/{commentId}` | todo:comment |
| GET | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/worklogs` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/worklogs` | todo:worklog |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/worklogs/{worklogId}` | todo:worklog |
| GET | `/api/v1/projects/{projectSlug}/{workType}/todos/{id}/activity` | board:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/board/share` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/board/share` | project:configure |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/board/share` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/board/export` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/board/import` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-board/export` | board:view:project |
| POST | `/api/v1/projects/{projectSlug}/{workType}/project-board/import` | board:manage:project |
| GET | `/api/v1/projects/{projectSlug}/{workType}/webhooks` | project:configure |
| POST | `/api/v1/projects/{projectSlug}/{workType}/webhooks` | project:configure |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/webhooks/{id}` | project:configure |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/webhooks/{id}` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/webhook-records` | project:configure |
| GET | `/api/v1/public/board/{token}` | 匿名 |
| GET | `/api/v1/projects/{projectSlug}/{workType}/notes` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/notes` | todo:create |
| POST | `/api/v1/projects/{projectSlug}/{workType}/notes/batch-delete` | todo:delete |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/notes/{id}` | todo:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/notes/{id}` | todo:delete |
| POST | `/api/v1/projects/{projectSlug}/{workType}/notes/{id}/restore` | todo:delete |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/notes` | todo:delete |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/notes/{id}/position` | todo:edit |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/notes/{id}/tag` | todo:edit |
| GET | `/api/v1/projects/{projectSlug}/{workType}/canvases` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/canvases` | todo:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/canvases/{id}` | todo:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/canvases/{id}` | todo:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/canvases/{id}/strokes` | board:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/canvases/{id}/strokes` | todo:edit |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-canvases` | board:view:project |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-canvases/{id}/strokes` | board:view:project |
| GET | `/api/v1/projects/{projectSlug}/{workType}/project-notes` | board:view:project |
| GET | `/api/v1/projects/{projectSlug}/{workType}/schedules` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/schedules` | schedule:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/schedules/{id}` | schedule:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/schedules/{id}` | schedule:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/schedule-categories` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/schedule-categories` | schedule:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/schedule-categories/{id}` | schedule:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/schedule-categories/{id}` | schedule:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/workdays` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/workdays` | schedule:create |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/workdays/{date}` | schedule:delete |
| GET | `/api/v1/projects/{projectSlug}/process-overview` | board:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/phases` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/phases` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/phases/{id}` | board:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/phases/{id}` | project:configure |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/phases/{id}` | project:configure |
| POST | `/api/v1/projects/{projectSlug}/{workType}/phases/{id}/advance` | project:configure |
| POST | `/api/v1/projects/{projectSlug}/{workType}/phases/{id}/rollback` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/phase-checklist` | board:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/phase-checklist/{id}` | project:configure |
| GET | `/api/v1/projects/{projectSlug}/{workType}/milestones` | board:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/milestones` | project:configure |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/milestones/{id}` | project:configure |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/milestones/{id}` | project:configure |

## 二、表结构（24 张表）

- `pm_lane`
- `pm_todo`
- `pm_todo_link`
- `pm_note`
- `pm_note_box`
- `pm_note_tag`
- `pm_canvas`
- `pm_note_canvas`
- `pm_canvas_draw`
- `pm_meeting`
- `pm_meeting_minutes`
- `pm_schedule_category`
- `pm_schedule`
- `pm_schedule_ext`
- `pm_workday`
- `pm_todo_comment`
- `pm_todo_activity`
- `pm_board_share`
- `pm_todo_worklog`
- `pm_webhook`
- `pm_webhook_record`
- `pm_milestone`
- `pm_phase`
- `pm_checklist`

## 三、前端页面（16 页）

- `BoardShare.tsx`
- `BoardView.tsx`
- `CalendarModals.tsx`
- `CalendarView.tsx`
- `MeetingView.tsx`
- `NoteCanvas.tsx`
- `NoteGroupRail.tsx`
- `NoteMarkdown.tsx`
- `NoteMinimap.tsx`
- `NotePalette.tsx`
- `NoteWall.tsx`
- `PhaseView.tsx`
- `ProjectPlan.tsx`
- `TodoComments.tsx`
- `TodoWorklog.tsx`
- `WebhookModal.tsx`
