-- lifecycle 域 SQL（LC-08 运维值班与事件）——key 前缀 duty. / event.，避让 lc.sql / lc-risk.sql / lc-sprint.sql 既有键

-- name: duty.list
select id, project_id as "projectId", member, contact,
       start_date as "startDate", end_date as "endDate", create_time as "createTime"
from lc_duty where project_id = ? order by start_date desc, id desc

-- name: duty.insert
insert into lc_duty (project_id, member, contact, start_date, end_date, create_time)
values (?, ?, ?, ?, ?, ?)

-- name: duty.delete
delete from lc_duty where id = ? and project_id = ?

-- ---------- LC-08 事件登记与查询 ----------

-- name: event.list
select id, project_id as "projectId", code, title, level, status,
       found_at as "foundAt", responded_at as "respondedAt", resolved_at as "resolvedAt",
       duty_member as "dutyMember", root_cause as "rootCause", alert_ref as "alertRef",
       creator, create_time as "createTime"
from lc_event where project_id = ? order by id desc

-- name: event.get
select id, project_id as "projectId", code, title, level, status,
       found_at as "foundAt", responded_at as "respondedAt", resolved_at as "resolvedAt",
       duty_member as "dutyMember", root_cause as "rootCause", alert_ref as "alertRef",
       creator, create_time as "createTime"
from lc_event where id = ? and project_id = ?

-- name: event.nextCode
select count(1) + 1 as "next" from lc_event where project_id = ?

-- name: event.insert
insert into lc_event (project_id, code, title, level, status, found_at, duty_member, alert_ref, creator, create_time)
values (?, ?, ?, ?, 'FOUND', ?, ?, ?, ?, ?)

-- ---------- 节点流转：三条专用键防串状态（where 带前态守卫，rows==0 即状态已流转） ----------

-- name: event.markResponded
update lc_event set status = 'RESPONDING', responded_at = ?
where id = ? and status = 'FOUND'

-- name: event.markResolved
update lc_event set status = 'RESOLVED', resolved_at = ?, root_cause = ?
where id = ? and status = 'RESPONDING'

-- name: event.markReviewed
update lc_event set status = 'REVIEWED'
where id = ? and status = 'RESOLVED'
