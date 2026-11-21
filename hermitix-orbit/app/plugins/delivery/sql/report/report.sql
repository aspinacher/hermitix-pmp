-- name: report.detail.select
select id, plan_id as "planId", plan_name as "planName", execution_id as "executionId", status, total, passed, failed, skipped, pass_rate as "passRate", trigger_type as "triggerType", start_time as "startTime", end_time as "endTime", duration_ms as "durationMs" from report where id = ? and project_id = ? and work_type = ?

-- name: report.detail.caseResults
select case_id as "caseId", case_name as "caseName", status, duration_ms as "durationMs", message from report_case_result where report_id = ? order by id

-- name: report.list.list
select id, plan_id as "planId", plan_name as "planName", execution_id as "executionId", status, total, passed, failed, skipped, pass_rate as "passRate", trigger_type as "triggerType", start_time as "startTime", end_time as "endTime", duration_ms as "durationMs", coalesce((select e.archived from report_ext e where e.report_id = report.id), 0) as archived from report 

-- name: report.list.count
select count(*) from report 

-- name: report.list.order
 order by id desc

-- name: report.list.where
where project_id = ? and work_type = ? and not exists (select 1 from report_ext e where e.report_id = report.id and e.is_deleted = 1)

-- name: report.list.whereKeyword
 and (plan_name like ? or execution_id like ?)

-- name: report.manage.exists
select id from report where id = ? and project_id = ? and work_type = ?

-- name: report.manage.extExists
select report_id from report_ext where report_id = ?

-- name: report.manage.extInsert
insert into report_ext (report_id, is_deleted, archived, update_time) values (?, ?, ?, ?)

-- name: report.manage.extDelete
update report_ext set is_deleted = ?, update_time = ? where report_id = ?

-- name: report.manage.extArchive
update report_ext set archived = ?, update_time = ? where report_id = ?

-- name: report.ingest.byExecution
select id from report where execution_id = ? and project_id = ? and work_type = ?

-- name: report.ingest.insert
insert into report (project_id, work_type, plan_id, plan_name, execution_id, status, total, passed, failed, skipped, pass_rate, trigger_type, start_time, end_time, duration_ms) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
