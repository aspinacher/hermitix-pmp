-- plan 插件 SQL 目录：代码按 key 引用（ctx.sql("plan.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头，如 .executions.access / .list.order / .list.where*）与基础语句拼接使用，**前导空格是语义的一部分**。

-- name: plan.exists
select id from test_plan where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: plan.insert
insert into test_plan (project_id, work_type, name, description, environment, case_ids, status, schedule_type, cron_expression, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, 0)
-- name: plan.update
update test_plan set name = ?, description = ?, environment = ?, case_ids = ?, status = ?, schedule_type = ?, cron_expression = ?, update_time = ? where id = ? and is_deleted = 0
-- name: plan.statusById
select status from test_plan where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: plan.softDelete
update test_plan set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: plan.detail.select
select id, name, description, environment, case_ids as "caseIds", status, schedule_type as "scheduleType", cron_expression as "cronExpression", creator, create_time as "createTime", update_time as "updateTime" from test_plan where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: plan.list.list
select p.id, p.name, p.description, p.environment, p.case_ids as "caseIds", p.status, p.schedule_type as "scheduleType", p.cron_expression as "cronExpression", p.creator, p.create_time as "createTime", p.update_time as "updateTime", s.start_date as "startDate", s.end_date as "endDate", a.actual_start as "actualStart", a.actual_end as "actualEnd", a.effort as effort, pi.iteration_id as "iterationId", i.name as "iterationName" from test_plan p left join plan_schedule s on s.plan_id = p.id left join plan_actual a on a.plan_id = p.id left join plan_iteration pi on pi.plan_id = p.id left join sys_project_iteration i on i.id = pi.iteration_id
-- name: plan.list.count
select count(*) from test_plan p
-- name: plan.list.where
where p.is_deleted = 0 and p.project_id = ? and p.work_type = ?
-- name: plan.list.whereKeyword
 and (p.name like ? or p.description like ?)
-- name: plan.list.whereStatus
 and p.status = ?
-- name: plan.list.whereEnvironment
 and p.environment = ?
-- name: plan.list.whereCreator
 and p.creator = ?
-- name: plan.list.whereIteration
 and exists (select 1 from plan_iteration pi where pi.plan_id = p.id and pi.iteration_id = ?)
-- name: plan.list.order
 order by p.id desc

-- name: plan.executions.list
select e.id, e.status, e.trigger_type as "triggerType", e.start_time as "startTime", e.plan_id as "planId", pl.name as "planName", p.id as "projectId", p.slug as "projectSlug", p.name as "projectName", p.system_id as "systemId", e.work_type as "workType" from plan_execution e join test_plan pl on pl.id = e.plan_id join sys_project p on p.id = e.project_id where e.status = 'RUNNING' and p.is_deleted = 0
-- name: plan.executions.access
 and (p.visibility = 'PUBLIC' or exists (select 1 from sys_project_member m where m.project_id = p.id and m.user_id = ?))
-- name: plan.executions.order
 order by e.id desc limit 20

-- name: plan.execution.insert
insert into plan_execution (project_id, work_type, plan_id, trigger_type, status, start_time, operator, create_time) values (?, ?, ?, ?, 'RUNNING', ?, ?, ?)
-- name: plan.execution.insertHook
insert into plan_execution (project_id, work_type, plan_id, trigger_type, status, start_time, operator, create_time) values (?, ?, ?, 'HOOK', 'RUNNING', ?, ?, ?)
-- name: plan.scheduled.plans
select id, project_id as "projectId", work_type as "workType", cron_expression as "cronExpression" from test_plan where is_deleted = 0 and status = 'ACTIVE' and schedule_type = 'CRON' and cron_expression is not null and cron_expression <> ''

-- name: plan.hook.select
select token, enabled, branch_filter as "branchFilter", update_time as "updateTime" from plan_hook where plan_id = ?
-- name: plan.hook.selectToken
select token from plan_hook where plan_id = ?
-- name: plan.hook.insert
insert into plan_hook (plan_id, token, enabled, branch_filter, update_time) values (?, ?, ?, ?, ?)
-- name: plan.hook.update
update plan_hook set token = ?, enabled = ?, branch_filter = ?, update_time = ? where plan_id = ?
-- name: plan.hook.byToken
select h.enabled, h.branch_filter as "branchFilter", p.id as "planId", p.project_id as "projectId", p.work_type as "workType" from plan_hook h join test_plan p on p.id = h.plan_id where h.token = ? and p.is_deleted = 0

-- name: plan.iteration.exists
select id from sys_project_iteration where id = ? and project_id = ? and is_deleted = 0
-- name: plan.iteration.update
update plan_iteration set iteration_id = ?, update_time = ? where plan_id = ?
-- name: plan.iteration.deleteByPlan
delete from plan_iteration where plan_id = ?
-- name: plan.iteration.insert
insert into plan_iteration (plan_id, iteration_id, update_time) values (?, ?, ?)
-- name: plan.iterations.list
select id, name, code, status from sys_project_iteration where project_id = ? and is_deleted = 0 order by (start_date is null), start_date desc, id desc

-- name: plan.schedule.update
update plan_schedule set start_date = ?, end_date = ? where plan_id = ?
-- name: plan.schedule.insert
insert into plan_schedule (plan_id, start_date, end_date) values (?, ?, ?)
-- name: plan.actual.update
update plan_actual set actual_start = ?, actual_end = ?, effort = ? where plan_id = ?
-- name: plan.actual.insert
insert into plan_actual (plan_id, actual_start, actual_end, effort) values (?, ?, ?, ?)
