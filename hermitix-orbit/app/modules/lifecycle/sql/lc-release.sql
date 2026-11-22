-- lifecycle 域 SQL（LC-07 发布计划与上线检查单）——key 前缀 release. / releaseCheck.，避让 lc.sql 既有键

-- name: release.list
select r.id, r.project_id as "projectId", r.version, r.window_start as "windowStart", r.window_end as "windowEnd",
       r.scope_text as "scopeText", r.rollback_plan as "rollbackPlan", r.status, r.executor,
       r.create_time as "createTime",
       (select count(1) from lc_release_check c where c.release_id = r.id) as "checkTotal",
       (select count(1) from lc_release_check c where c.release_id = r.id and c.result = 1) as "checkPassed"
from lc_release r
where r.project_id = ?
order by r.id desc

-- name: release.get
select id, project_id as "projectId", version, window_start as "windowStart", window_end as "windowEnd",
       scope_text as "scopeText", rollback_plan as "rollbackPlan", status, executor, create_time as "createTime"
from lc_release where id = ? and project_id = ?

-- name: release.insert
insert into lc_release (project_id, version, window_start, window_end, scope_text, rollback_plan, status, executor, create_time)
values (?, ?, ?, ?, ?, ?, 'PLANNED', ?, ?)

-- name: release.update
update lc_release set status = ?, executor = ?
where id = ? and project_id = ?

-- ---------- LC-07 上线检查单 ----------

-- name: releaseCheck.list
select id, release_id as "releaseId", grp, item_text as "itemText", sort,
       done_by as "doneBy", done_at as "doneAt", result, note
from lc_release_check
where release_id = ?
order by case grp when 'PRE' then 0 when 'DURING' then 1 else 2 end, sort, id

-- name: releaseCheck.deleteAll
delete from lc_release_check where release_id = ?

-- name: releaseCheck.insert
insert into lc_release_check (release_id, grp, item_text, sort)
values (?, ?, ?, ?)

-- name: releaseCheck.get
select id, release_id as "releaseId", grp, item_text as "itemText", sort,
       done_by as "doneBy", done_at as "doneAt", result, note
from lc_release_check where id = ?

-- name: releaseCheck.update
update lc_release_check set done_by = ?, done_at = ?, result = ?, note = ?
where id = ? and release_id = ?

-- name: releaseCheck.countPending
select count(1) as "pending" from lc_release_check where release_id = ? and result <> 1
