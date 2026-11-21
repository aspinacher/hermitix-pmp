-- project-board 插件 SQL 目录：代码按 key 引用（ctx.sql("project-board.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头，如 .archived / .order / .listWhere.*）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。

-- name: project-board.canvas.idInProject
select id from pm_canvas where id = ? and project_id = ? and is_deleted = 0
-- name: project-board.canvas.id
select id from pm_canvas where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.canvas.first
select id from pm_canvas where project_id = ? and work_type = ? and is_deleted = 0 order by order_index, id limit 1
-- name: project-board.canvas.insertDefault
insert into pm_canvas (project_id, work_type, name, order_index, create_time, update_time, is_deleted) values (?, ?, ?, 0, ?, ?, 0)
-- name: project-board.canvas.idByName
select id from pm_canvas where project_id = ? and work_type = ? and name = ?
-- name: project-board.canvas.idByNameAlive
select id from pm_canvas where project_id = ? and work_type = ? and name = ? and is_deleted = 0
-- name: project-board.canvas.idByNameAliveExcl
select id from pm_canvas where project_id = ? and work_type = ? and name = ? and id <> ? and is_deleted = 0
-- name: project-board.canvas.nextOrder
select coalesce(max(order_index), -1) + 1 as next from pm_canvas where project_id = ? and work_type = ?
-- name: project-board.canvas.insert
insert into pm_canvas (project_id, work_type, name, order_index, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, 0)
-- name: project-board.canvas.rename
update pm_canvas set name = ?, update_time = ? where id = ?
-- name: project-board.canvas.delete
delete from pm_canvas where id = ?
-- name: project-board.canvas.listProject
select c.id, c.name, c.work_type as "workType", c.create_time as "createTime", c.update_time as "updateTime", (select count(*) from pm_note n join pm_note_canvas x on x.note_id = n.id   where x.canvas_id = c.id and n.is_deleted = 0) as "noteCount" from pm_canvas c where c.project_id = ? and c.is_deleted = 0 order by c.work_type, c.order_index, c.id
-- name: project-board.canvas.list
select c.id, c.name, c.work_type as "workType", c.create_time as "createTime", c.update_time as "updateTime", (select count(*) from pm_note n join pm_note_canvas x on x.note_id = n.id   where x.canvas_id = c.id and n.is_deleted = 0) as "noteCount" from pm_canvas c where c.project_id = ? and c.work_type = ? and c.is_deleted = 0 order by c.order_index, c.id
-- name: project-board.canvasDraw.getStrokes
select strokes from pm_canvas_draw where canvas_id = ?
-- name: project-board.canvasDraw.updateStrokes
update pm_canvas_draw set strokes = ?, update_time = ? where canvas_id = ?
-- name: project-board.canvasDraw.insertStrokes
insert into pm_canvas_draw (canvas_id, strokes, update_time) values (?, ?, ?)

-- name: project-board.lane.list
select id, name, is_done as "isDone", order_index as "orderIndex", wip_limit as "wipLimit", color from pm_lane where project_id = ? and work_type = ? order by order_index, id
-- name: project-board.lane.exportList
select id, name, is_done as "isDone", color from pm_lane where project_id = ? and work_type = ? order by order_index, id
-- name: project-board.lane.workTypes
select distinct work_type as "workType" from pm_lane where project_id = ? order by work_type
-- name: project-board.lane.publicList
select id, name, is_done as "isDone", order_index as "orderIndex", color from pm_lane where project_id = ? and work_type = ? order by order_index, id
-- name: project-board.lane.insertBasic
insert into pm_lane (project_id, work_type, name, is_done, order_index, color, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?)
-- name: project-board.lane.insert
insert into pm_lane (project_id, work_type, name, is_done, order_index, wip_limit, color, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: project-board.lane.idByName
select id from pm_lane where project_id = ? and work_type = ? and name = ?
-- name: project-board.lane.idExists
select id from pm_lane where id = ? and project_id = ? and work_type = ?
-- name: project-board.lane.getById
select id, is_done as "isDone" from pm_lane where id = ? and project_id = ? and work_type = ?
-- name: project-board.lane.getWithName
select id, name, is_done as "isDone" from pm_lane where id = ? and project_id = ? and work_type = ?
-- name: project-board.lane.getDetail
select id, is_done as "isDone", order_index as "orderIndex", wip_limit as "wipLimit", color from pm_lane where id = ? and project_id = ? and work_type = ?
-- name: project-board.lane.name
select name from pm_lane where id = ?
-- name: project-board.lane.maxOrder
select coalesce(max(order_index), -1) as "maxOrder" from pm_lane where project_id = ? and work_type = ?
-- name: project-board.lane.maxIndex
select coalesce(max(order_index), -1) as "maxIndex" from pm_lane where project_id = ? and work_type = ?
-- name: project-board.lane.countDone
select count(*) from pm_lane where project_id = ? and work_type = ? and is_done = 1
-- name: project-board.lane.countDoneExcl
select count(*) from pm_lane where project_id = ? and work_type = ? and is_done = 1 and id <> ?
-- name: project-board.lane.update
update pm_lane set name = ?, is_done = ?, order_index = ?, wip_limit = ?, color = ?, update_time = ? where id = ?
-- name: project-board.lane.deleteByScope
delete from pm_lane where project_id = ? and work_type = ?
-- name: project-board.lane.delete
delete from pm_lane where id = ? and project_id = ? and work_type = ?

-- name: project-board.lane.order
-- 「管理阶段」重排：按提交顺序把 order_index 重写为 0,1,2…（集合校验在 LaneOrder 里做）
update pm_lane set order_index = ?, update_time = ? where id = ? and project_id = ? and work_type = ?

-- name: project-board.todo.viewList
select id, lane_id as "laneId", title, description, priority, assignee, tags, sort_rank as `rank`, version, archived, (select coalesce(sum(w.hours), 0) from pm_todo_worklog w  where w.todo_id = pm_todo.id and w.is_deleted = 0) as "worklogHours", done_at as "doneAt" from pm_todo where project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.viewList.archived
 and archived = 0
-- name: project-board.todo.viewList.order
 order by lane_id, sort_rank, id
-- name: project-board.todo.exportList
select lane_id as "laneId", title, description, priority, assignee, tags, done_at as "doneAt" from pm_todo where project_id = ? and work_type = ? and is_deleted = 0 and archived = 0 order by lane_id, sort_rank, id
-- name: project-board.todo.publicList
select id, lane_id as "laneId", title, description, priority, assignee, tags, sort_rank as `rank` from pm_todo where project_id = ? and work_type = ? and is_deleted = 0 and archived = 0 order by lane_id, sort_rank, id
-- name: project-board.todo.insert
insert into pm_todo (project_id, work_type, lane_id, title, description, priority, assignee, tags, sort_rank, version, reporter, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 0)
-- name: project-board.todo.insertMulti
-- S-53 批量导入用：列同上，但**全部走参数**（含 version / is_deleted）——Java 侧只拼占位元组 `(?,…)`，
-- 故源码不含任何 SQL 文本。每行占位元组自带前导空格，本键**无需以空格结尾**。
insert into pm_todo (project_id, work_type, lane_id, title, description, priority, assignee, tags, sort_rank, version, reporter, create_time, update_time, is_deleted) values
-- name: project-board.todo.maxRank
select coalesce(max(sort_rank), 0) as "maxRank" from pm_todo where project_id = ? and work_type = ? and lane_id = ? and is_deleted = 0
-- name: project-board.todo.idExists
select id from pm_todo where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.idTitle
select id, title from pm_todo where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.idVersion
select id, version from pm_todo where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.getForMove
select id, version, lane_id as "laneId", sort_rank as `rank` from pm_todo where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.softDeleteByScope
update pm_todo set is_deleted = 1 where project_id = ? and work_type = ?
-- name: project-board.todo.softDeleteById
update pm_todo set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.archive
update pm_todo set archived = ?, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todo.move
update pm_todo set lane_id = ?, sort_rank = ?, version = version + 1, done_at = ?, update_time = ? where id = ?
-- name: project-board.todo.update
update pm_todo set title = ?, description = ?, priority = ?, assignee = ?, tags = ?, version = version + 1, update_time = ? where id = ?
-- name: project-board.todo.deleteByLane
delete from pm_todo where lane_id = ? and project_id = ? and work_type = ?
-- name: project-board.todo.list
select id, lane_id as "laneId", title, priority, assignee, tags, sort_rank as `rank`, version, done_at as "doneAt" from pm_todo
-- name: project-board.todo.listCount
select count(*) from pm_todo
-- name: project-board.todo.listWhere
 where is_deleted = 0 and archived = 0 and project_id = ? and work_type = ?
-- name: project-board.todo.listWhere.lane
 and lane_id = ?
-- name: project-board.todo.listWhere.keyword
 and title like ?
-- name: project-board.todo.listOrder
 order by lane_id, sort_rank, id

-- name: project-board.todoActivity.insert
insert into pm_todo_activity (project_id, work_type, todo_id, kind, detail, operator, create_time) values (?, ?, ?, ?, ?, ?, ?)
-- name: project-board.todoActivity.list
select id, kind, detail, operator, create_time as "createTime" from pm_todo_activity where todo_id = ? order by id desc limit 100

-- name: project-board.todoComment.getOwned
select id, author from pm_todo_comment where id = ? and todo_id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todoComment.insert
insert into pm_todo_comment (project_id, work_type, todo_id, content, mentions, author, create_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.todoComment.list
select id, content, mentions, author, create_time as "createTime" from pm_todo_comment where todo_id = ? and is_deleted = 0 order by id
-- name: project-board.todoComment.softDelete
update pm_todo_comment set is_deleted = 1 where id = ? and is_deleted = 0

-- name: project-board.todoWorklog.getOwned
select id, author from pm_todo_worklog where id = ? and todo_id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.todoWorklog.insert
insert into pm_todo_worklog (project_id, work_type, todo_id, hours, note, work_date, author, create_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.todoWorklog.list
select id, hours, note, work_date as "workDate", author, create_time as "createTime" from pm_todo_worklog where todo_id = ? and is_deleted = 0 order by id desc
-- name: project-board.todoWorklog.sumHours
select coalesce(sum(hours), 0) as total from pm_todo_worklog where todo_id = ? and is_deleted = 0
-- name: project-board.todoWorklog.softDelete
update pm_todo_worklog set is_deleted = 1 where id = ? and is_deleted = 0

-- name: project-board.member.list
select m.user_id as "userId", u.username as username, u.nickname as nickname, m.project_role as "projectRole" from sys_project_member m left join sys_user u on u.id = m.user_id where m.project_id = ? order by m.id
-- name: project-board.project.nameSlug
select name, slug from sys_project where id = ?
-- name: project-board.config.defaultLanes
select config_value from sys_config where config_key = 'board.default.lanes'

-- name: project-board.share.delete
delete from pm_board_share where project_id = ? and work_type = ?
-- name: project-board.share.token
select token from pm_board_share where project_id = ? and work_type = ?
-- name: project-board.share.insert
insert into pm_board_share (token, project_id, work_type, create_time) values (?, ?, ?, ?)
-- name: project-board.share.byToken
select project_id as "projectId", work_type as "workType" from pm_board_share where token = ?

-- name: project-board.myTodos.list
select t.id, t.title, t.priority, t.lane_id as "laneId", t.version, (select l2.id from pm_lane l2 where l2.project_id = t.project_id and l2.work_type = t.work_type and l2.is_done = 1 limit 1) as "doneLaneId", p.id as "projectId", p.slug as "projectSlug", p.name as "projectName", p.system_id as "systemId", t.work_type as "workType" from pm_todo t join pm_lane l on l.id = t.lane_id join sys_project p on p.id = t.project_id where t.is_deleted = 0 and t.archived = 0 and l.is_done = 0 and p.is_deleted = 0 and t.assignee = ?
-- name: project-board.myTodos.list.order
 order by t.id desc limit 20
-- name: project-board.myTodos.access
 and (p.visibility = 'PUBLIC' or exists (select 1 from sys_project_member m where m.project_id = p.id and m.user_id = ?))

-- name: project-board.meeting.findById
select id, status from pm_meeting where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.meeting.idExists
select id from pm_meeting where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.meeting.insert
insert into pm_meeting (project_id, work_type, title, type, agenda, start_time, end_time, location, link, attendees, status, creator, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: project-board.meeting.update
update pm_meeting set title = ?, type = ?, agenda = ?, start_time = ?, end_time = ?, location = ?, link = ?, attendees = ?, status = ?, update_time = ? where id = ?
-- name: project-board.meeting.softDelete
update pm_meeting set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- name: project-board.meeting.list
select id, title, type, agenda, start_time as "startTime", end_time as "endTime", location, link, attendees, status, creator, update_time as "updateTime" from pm_meeting where project_id = ? and work_type = ? and is_deleted = 0 order by (start_time is null), start_time desc, id desc

-- name: project-board.meetingMinutes.get
select content, decisions, action_items as "actionItems", update_time as "updateTime" from pm_meeting_minutes where meeting_id = ?
-- name: project-board.meetingMinutes.insert
insert into pm_meeting_minutes (meeting_id, content, decisions, action_items, update_time) values (?, ?, ?, ?, ?)
-- name: project-board.meetingMinutes.update
update pm_meeting_minutes set content = ?, decisions = ?, action_items = ?, update_time = ? where meeting_id = ?

-- name: project-board.note.selectBase
select n.id, n.content, n.color, n.creator, n.create_time as "createTime", n.update_time as "updateTime", coalesce(t.tag, '') as tag, coalesce(b.x, 0) as x, coalesce(b.y, 0) as y, coalesce(b.w, 220) as w, coalesce(b.h, 140) as h from pm_note n left join pm_note_box b on b.note_id = n.id left join pm_note_tag t on t.note_id = n.id left join pm_note_canvas c on c.note_id = n.id
-- name: project-board.note.listProject
 where n.project_id = ? and c.canvas_id = ? and n.is_deleted = 0 order by n.update_time desc, n.id desc
-- name: project-board.note.listWhere
 where n.project_id = ? and n.work_type = ? and n.is_deleted = 0
-- name: project-board.note.listWhere.canvas
 and c.canvas_id = ?
-- name: project-board.note.listOrder
 order by n.update_time desc, n.id desc
-- name: project-board.note.idExists
select id from pm_note where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.note.insert
insert into pm_note (project_id, work_type, content, color, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.note.update
update pm_note set content = ?, color = ?, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.note.softDelete
update pm_note set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.note.softDeleteGuarded
update pm_note set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.note.softDeleteByCanvas
update pm_note set is_deleted = 1, update_time = ? where id in (select note_id from pm_note_canvas where canvas_id = ?)
-- name: project-board.note.restore
update pm_note set is_deleted = 0, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 1
-- name: project-board.noteBox.insert
insert into pm_note_box (note_id, x, y, w, h) values (?, ?, ?, ?, ?)
-- name: project-board.noteBox.update
update pm_note_box set x = ?, y = ?, w = ?, h = ? where note_id = ?
-- name: project-board.noteCanvas.insert
insert into pm_note_canvas (note_id, canvas_id) values (?, ?)
-- name: project-board.noteCanvas.deleteByCanvas
delete from pm_note_canvas where canvas_id = ?
-- name: project-board.noteTag.delete
delete from pm_note_tag where note_id = ?
-- name: project-board.noteTag.insert
insert into pm_note_tag (note_id, tag, update_time) values (?, ?, ?)
-- name: project-board.noteTag.update
update pm_note_tag set tag = ?, update_time = ? where note_id = ?

-- name: project-board.scheduleCategory.idExists
select id from pm_schedule_category where id = ? and project_id = ? and work_type = ?
-- name: project-board.scheduleCategory.idByName
select id from pm_schedule_category where project_id = ? and work_type = ? and name = ?
-- name: project-board.scheduleCategory.idByNameExcl
select id from pm_schedule_category where project_id = ? and work_type = ? and name = ? and id <> ?
-- name: project-board.scheduleCategory.insert
insert into pm_schedule_category (project_id, work_type, name, color, order_index, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?)
-- name: project-board.scheduleCategory.update
update pm_schedule_category set name = ?, color = ?, order_index = ?, update_time = ? where id = ?
-- name: project-board.scheduleCategory.delete
delete from pm_schedule_category where id = ?
-- name: project-board.scheduleCategory.list
select id, name, color, order_index as "orderIndex" from pm_schedule_category where project_id = ? and work_type = ? order by order_index, id

-- name: project-board.schedule.idExists
select id from pm_schedule where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.schedule.insert
insert into pm_schedule (project_id, work_type, title, category_id, start_date, end_date, lunar, lunar_md, countdown, note, color, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.schedule.update
update pm_schedule set title = ?, category_id = ?, start_date = ?, end_date = ?, lunar = ?, lunar_md = ?, countdown = ?, note = ?, color = ?, update_time = ? where id = ?
-- name: project-board.schedule.clearCategory
update pm_schedule set category_id = null where category_id = ?
-- name: project-board.schedule.softDelete
update pm_schedule set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- name: project-board.schedule.list
select s.id, s.title, s.category_id as "categoryId", s.start_date as "startDate", s.end_date as "endDate", s.lunar, s.lunar_md as "lunarMd", s.countdown, s.note, s.color, s.creator, s.update_time as "updateTime", coalesce(e.annual, 0) as annual from pm_schedule s left join pm_schedule_ext e on e.schedule_id = s.id
-- name: project-board.schedule.listWhere
 where s.project_id = ? and s.work_type = ? and s.is_deleted = 0
-- name: project-board.schedule.listWhere.category
 and s.category_id = ?
-- name: project-board.schedule.listOrder
 order by s.start_date, s.id
-- name: project-board.scheduleExt.get
select schedule_id from pm_schedule_ext where schedule_id = ?
-- name: project-board.scheduleExt.insert
insert into pm_schedule_ext (schedule_id, annual, update_time) values (?, ?, ?)
-- name: project-board.scheduleExt.update
update pm_schedule_ext set annual = ?, update_time = ? where schedule_id = ?

-- name: project-board.webhook.idExists
select id from pm_webhook where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.webhook.insert
insert into pm_webhook (project_id, work_type, url, events, secret, enabled, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.webhook.update
update pm_webhook set url = ?, events = ?, secret = ?, enabled = ?, update_time = ? where id = ?
-- name: project-board.webhook.softDelete
update pm_webhook set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- name: project-board.webhook.list
select id, url, events, secret, enabled from pm_webhook where project_id = ? and work_type = ? and is_deleted = 0 order by id
-- name: project-board.webhook.listEnabled
select id, url, events, secret from pm_webhook where project_id = ? and work_type = ? and is_deleted = 0 and enabled = 1 order by id
-- name: project-board.webhookRecord.insert
insert into pm_webhook_record (webhook_id, event, status, detail, create_time) values (?, ?, ?, ?, ?)
-- name: project-board.webhookRecord.list
select r.id, r.event, r.status, r.detail, r.create_time as "createTime", w.url as url from pm_webhook_record r join pm_webhook w on w.id = r.webhook_id where w.project_id = ? and w.work_type = ? order by r.id desc limit 50

-- name: project-board.workday.getByDate
select work_date from pm_workday where work_date = ?
-- name: project-board.workday.insert
insert into pm_workday (work_date, kind, name, update_time) values (?, ?, ?, ?)
-- name: project-board.workday.update
update pm_workday set kind = ?, name = ?, update_time = ? where work_date = ?
-- name: project-board.workday.delete
delete from pm_workday where work_date = ?
-- name: project-board.workday.list
select work_date as date, kind, name from pm_workday
-- name: project-board.workday.listWhere
 where work_date like ?
-- name: project-board.workday.listOrder
 order by work_date

-- name: project-board.milestone.list
select id, name, status, due_date as "dueDate", owner, description, update_time as "updateTime" from pm_milestone where project_id = ? and work_type = ? and is_deleted = 0 order by due_date, id
-- name: project-board.milestone.idExists
select id from pm_milestone where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: project-board.milestone.insert
insert into pm_milestone (project_id, work_type, name, status, due_date, owner, description, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: project-board.milestone.update
update pm_milestone set name = ?, status = ?, due_date = ?, owner = ?, description = ?, update_time = ? where id = ?
-- name: project-board.milestone.softDelete
update pm_milestone set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0

-- ============ 项目阶段 pm_phase（T-8 PMP 融合）============

-- name: project-board.phase.listByProject
select id, project_id as "projectId", name, order_index as "orderIndex", status,
       planned_start as "plannedStart", planned_end as "plannedEnd",
       actual_start as "actualStart", actual_end as "actualEnd",
       owner, note, create_time as "createTime", update_time as "updateTime"
  from pm_phase where project_id = ? and is_deleted = 0 order by order_index, id

-- name: project-board.phase.get
select id, project_id as "projectId", name, order_index as "orderIndex", status,
       planned_start as "plannedStart", planned_end as "plannedEnd",
       actual_start as "actualStart", actual_end as "actualEnd",
       owner, note, create_time as "createTime", update_time as "updateTime"
  from pm_phase where id = ? and project_id = ? and is_deleted = 0

-- name: project-board.phase.maxOrder
select coalesce(max(order_index), -1) as m from pm_phase where project_id = ? and is_deleted = 0

-- name: project-board.phase.existsName
select count(1) as c from pm_phase where project_id = ? and name = ? and is_deleted = 0

-- name: project-board.phase.insert
insert into pm_phase (project_id, name, order_index, status, planned_start, planned_end,
                      owner, note, is_deleted, create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)

-- name: project-board.phase.update
update pm_phase set name = ?, order_index = ?, status = ?, planned_start = ?, planned_end = ?,
       actual_start = ?, actual_end = ?, owner = ?, note = ?, update_time = ?
 where id = ? and project_id = ?

-- name: project-board.phase.delete
-- 软删（与内核系统/项目一致）——唯一键 (project_id, name) 不含 is_deleted，
-- 故同 kernel.sql 的口径用 **concat()** 把 name 追加 #deleted-<id>，释放唯一键。
-- 这样「删掉启动阶段、再建一个同名阶段」不会撞 1002。
-- 注意：不能写 `name || '#deleted-' || id`——MySQL 默认把 `||` 当**逻辑或**（非拼接），
-- 会强制 name 转 DOUBLE 而报 "Truncated incorrect DOUBLE value"（SQLite 下却正常）。
update pm_phase set is_deleted = 1, name = concat(name, '#deleted-', id), update_time = ?
 where id = ? and project_id = ?

-- name: project-board.phase.countByProject
select count(1) as c from pm_phase where project_id = ? and is_deleted = 0

-- name: project-board.phase.seedDefaults
-- 项目首次进入阶段视图时种入默认四阶段（PMP 五大过程组，监控横跨故不单列）。
-- 幂等由调用方保证（先查 count，为 0 才种）。
insert into pm_phase (project_id, name, order_index, status, is_deleted, create_time, update_time)
values (?, ?, ?, 'PENDING', 0, ?, ?)

-- name: project-board.phase.nextByOrder
-- 推进时找「当前阶段之后」的第一个阶段（按 order_index，同序按 id 兜底）。
-- 最后一段之后没有后继，推进就只把当前置 DONE。
select id, name, status, order_index as "orderIndex"
  from pm_phase where project_id = ? and is_deleted = 0 and order_index > ?
 order by order_index, id limit 1

-- name: project-board.phase.markDone
-- 推进：当前阶段置 DONE，并补 actual_end。**已有值不覆盖**——实际完成时间只记第一次，
-- 反复推进/回退不该把历史事实改掉。
update pm_phase set status = 'DONE', actual_end = coalesce(actual_end, ?), update_time = ?
 where id = ? and project_id = ? and is_deleted = 0

-- name: project-board.phase.markActive
-- 推进的落点、也是回退的落点：置 ACTIVE 并补 actual_start（同样已有值不覆盖）。
update pm_phase set status = 'ACTIVE', actual_start = coalesce(actual_start, ?), update_time = ?
 where id = ? and project_id = ? and is_deleted = 0

-- name: project-board.phase.markPending
-- 回退：把后继阶段退回 PENDING，并清掉它的实际开始（回退也是项目事实，故只清时间不动名字）。
update pm_phase set status = 'PENDING', actual_start = null, update_time = ?
 where id = ? and project_id = ? and is_deleted = 0

-- name: project-board.phase.clearActualEnd
-- 回退当前阶段：清掉它被推进时写下的实际完成时间（状态在 update 里另行置回 ACTIVE）。
update pm_phase set actual_end = null, update_time = ?
 where id = ? and project_id = ? and is_deleted = 0

-- ============ 过程清单（PMP 49 过程的引导层载体，T-8 P1）============
-- 一个项目有一份清单，每项对应 PMP 的一个过程（或本平台的一个动作）。
-- **完成态自动判定**：项声明了 statsSql key 的，由该 count 查询 > 0 判「已做」；
-- 没声明的那类只能手工勾（用于「评审会开过了」这类无数据痕迹的过程）。
--
-- 为什么不跨插件查表：插件间不共享表（铁律）。故清单只覆盖 project-board 自己的域
-- （看板 / 迭代 / 里程碑 / 日程 / 便签墙 / 汇报），跨插件域等 ctx 具备统一定位能力后再补。

-- name: project-board.checklist.listByProject
select id, project_id as "projectId", phase, title, hint, order_index as "orderIndex",
       stats_sql as "statsKey", done_manual as "doneManual", create_time as "createTime"
  from pm_checklist where project_id = ? and is_deleted = 0 order by order_index, id

-- name: project-board.checklist.countByProject
select count(1) as c from pm_checklist where project_id = ? and is_deleted = 0

-- name: project-board.checklist.seedDefaults
-- 默认清单按阶段分组（只列平台真承载得动的过程，不虚设）。
insert into pm_checklist (project_id, phase, title, hint, order_index, stats_sql,
                          done_manual, is_deleted, create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)

-- name: project-board.checklist.flipManual
-- 手工勾选 / 取消勾选（stats_sql 为空的项才允许手点）。
update pm_checklist set done_manual = ?, update_time = ? where id = ? and project_id = ?

-- 清单项引用的统计口径（都存在本插件的 SQL 目录里，故可直接按 key 取用）

-- name: project-board.checklist.stat.lane
-- pm_lane **没有 is_deleted**（阶段物理删，同工作空间重建会复用）——
-- 照抄别的表的 is_deleted 过滤会直接 SQLITE_ERROR（no such column）。
-- 工作空间级表，按 work_type 过滤。
select count(1) as c from pm_lane where project_id = ? and work_type = ?

-- name: project-board.checklist.stat.todo
-- 必须带 work_type：PhaseChecklist 统一按 (projectId, workType) 传参，
-- 少一个占位符会让这条统计报错、清单项被打上「统计口径缺失」（对照 stat.lane / milestone / schedule / note）。
select count(1) as c from pm_todo where project_id = ? and work_type = ? and is_deleted = 0

-- name: project-board.checklist.stat.milestone
select count(1) as c from pm_milestone where project_id = ? and work_type = ? and is_deleted = 0

-- name: project-board.checklist.stat.schedule
select count(1) as c from pm_schedule where project_id = ? and work_type = ? and is_deleted = 0

-- name: project-board.checklist.stat.note
select count(1) as c from pm_note where project_id = ? and work_type = ? and is_deleted = 0
