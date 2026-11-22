-- lifecycle 域 SQL（LC-05 工时与迭代跟踪）：key 前缀 sprint./timesheet. 避让 lc.sql 既有键

-- name: sprint.list
select s.id, s.project_id as "projectId", s.name, s.start_date as "startDate", s.end_date as "endDate",
       s.goal_text as "goalText", s.status, s.create_time as "createTime", s.modify_time as "modifyTime",
       (select coalesce(sum(t.hours), 0) from lc_timesheet t where t.sprint_id = s.id) as "hoursTotal",
       (select count(1) from lc_timesheet t where t.sprint_id = s.id) as "entryCount"
from lc_sprint s
where s.project_id = ?
order by (s.status = 'ACTIVE') desc, s.id desc

-- name: sprint.get
select id, project_id as "projectId", name, start_date as "startDate", end_date as "endDate",
       goal_text as "goalText", status, create_time as "createTime", modify_time as "modifyTime"
from lc_sprint where id = ? and project_id = ?

-- name: sprint.insert
insert into lc_sprint (project_id, name, start_date, end_date, goal_text, status, create_time, modify_time)
values (?, ?, ?, ?, ?, ?, ?, ?)

-- name: sprint.update
update lc_sprint set name = ?, start_date = ?, end_date = ?, goal_text = ?, status = ?, modify_time = ?
where id = ? and project_id = ?

-- name: timesheet.list
select id, sprint_id as "sprintId", member, work_date as "workDate", hours, note,
       card_ref as "cardRef", create_time as "createTime"
from lc_timesheet where sprint_id = ?
order by work_date, member, id

-- name: timesheet.insert
insert into lc_timesheet (sprint_id, member, work_date, hours, note, card_ref, create_time)
values (?, ?, ?, ?, ?, ?, ?)

-- name: timesheet.get
select id, sprint_id as "sprintId", member, work_date as "workDate", hours, note,
       card_ref as "cardRef", create_time as "createTime"
from lc_timesheet where id = ? and sprint_id = ?

-- name: timesheet.delete
delete from lc_timesheet where id = ? and sprint_id = ?

-- name: timesheet.sum
select coalesce(sum(hours), 0) as "hoursTotal",
       count(1) as "entries",
       count(distinct member) as "members",
       count(distinct card_ref) as "cardLinks"
from lc_timesheet where sprint_id = ?
