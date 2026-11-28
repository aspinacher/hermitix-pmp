-- defect 插件 SQL 目录：代码按 key 引用（ctx.sql("defect.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（如 .where* / .listOrder / .myDefects.access，常以空格开头）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。
-- `defect.common.defectExists` / `defect.common.defectStatus` 为多处复用的同一语句体（去重共用）。

-- name: defect.common.defectExists
select id from m11_defect where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: defect.common.defectStatus
select status from m11_defect where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: defect.common.assigneeId
select assignee_id as "assigneeId" from m11_defect where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: defect.category.list
select id, work_type as "workType", name, color, order_index as "orderIndex", enabled from m11_defect_category where work_type = ? and is_deleted = 0 order by order_index, id
-- name: defect.category.exists
select id from m11_defect_category where work_type = ? and name = ? and is_deleted = 0
-- name: defect.category.existsExcl
select id from m11_defect_category where work_type = ? and name = ? and id <> ? and is_deleted = 0
-- name: defect.category.get
select id, work_type as "workType", name from m11_defect_category where id = ? and is_deleted = 0
-- name: defect.category.nextOrder
select coalesce(max(order_index), -1) + 1 as next from m11_defect_category where work_type = ?
-- name: defect.category.count
select count(*) as n from m11_defect_category where work_type = ? and is_deleted = 0
-- name: defect.category.insert
insert into m11_defect_category (work_type, name, color, order_index, enabled, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 0)
-- name: defect.category.insertDefault
insert into m11_defect_category (work_type, name, color, order_index, enabled, create_time, update_time, is_deleted) values (?, ?, null, ?, 1, ?, ?, 0)
-- name: defect.category.update
update m11_defect_category set name = ?, color = ?, order_index = ?, enabled = ?, update_time = ? where id = ?
-- name: defect.category.softDelete
-- 软删**同时改写 name** 释放唯一键（S-173 + S-149 口径，循 ScenarioDelete / chaos_scenario）：
-- 唯一键含 is_deleted，但改名更稳（也防「删同名再建」在边界条件下撞键）。concat 不用 `||`（MySQL 里 `||` 是逻辑或）。
update m11_defect_category set is_deleted = 1, name = concat(name, '#deleted#', id), update_time = ? where id = ? and is_deleted = 0

-- name: defect.create.insert
insert into m11_defect (project_id, work_type, title, description, module, severity, priority, status, assignee, reporter, environment, version, category, assignee_id, resolution, source, repro_chance, steps, expected, actual, fix_version, due_date, tags, iteration_id, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 'NEW', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)

-- 转缺陷只读来源：不跨域写 test_case / lc_requirement。
-- name: defect.convert.caseSource
select id, name as title, description from test_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: defect.convert.requirementSource
select id, title, description from lc_requirement where id = ? and project_id = ?
-- name: defect.convert.attachmentSource
select token, filename, content_type as "contentType", size from sys_upload where token = ?

-- name: defect.delete.softDelete
update m11_defect set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: defect.detail.where
 where d.id = ? and d.project_id = ? and d.is_deleted = 0
-- name: defect.detail.whereType
 where d.id = ? and d.project_id = ? and d.work_type = ? and d.is_deleted = 0
-- name: defect.detail.select
select d.id, d.title, d.description, d.module, d.severity, d.priority, d.status, d.assignee, d.reporter, d.environment, d.version, d.work_type as "workType", d.category as category, d.assignee_id as "assigneeId", d.resolution as resolution, d.source as source, d.repro_chance as "reproChance", d.steps as steps, d.expected as expected, d.actual as actual, d.fix_version as "fixVersion", d.due_date as "dueDate", d.tags as tags, p.name as "projectName", p.slug as "projectSlug", s.name as "systemName", s.code as "systemCode", d.create_time as "createTime", d.update_time as "updateTime" from m11_defect d left join sys_project p on p.id = d.project_id left join sys_system s on s.id = p.system_id

-- name: defect.iteration.iterationExists
select id from sys_project_iteration where id = ? and project_id = ? and is_deleted = 0
-- name: defect.iteration.set
update m11_defect set iteration_id = ?, update_time = ? where id = ? and is_deleted = 0
-- name: defect.iteration.clear
update m11_defect set iteration_id = null, update_time = ? where id = ? and is_deleted = 0

-- name: defect.iterations.list
select id, name, code, status from sys_project_iteration where project_id = ? and is_deleted = 0 order by (start_date is null), start_date desc, id desc

-- name: defect.link.exists
select id from m11_defect_link where defect_id = ? and ref_type = ? and ref_id = ?
-- name: defect.link.insert
insert into m11_defect_link (defect_id, ref_type, ref_id) values (?, ?, ?)

-- name: defect.list.where
 where d.is_deleted = 0 and d.project_id = ?
-- name: defect.list.whereType
 and d.work_type = ?
-- name: defect.list.whereKeyword
 and (d.title like ? or d.description like ?)
-- name: defect.list.whereField
 and d.
-- name: defect.list.whereFieldValue
 = ?
-- name: defect.list.whereCategory
 and d.category = ?
-- name: defect.list.whereAssigneeId
 and d.assignee_id = ?
-- name: defect.list.whereSource
 and d.source = ?
-- name: defect.list.whereRef
 and exists (select 1 from m11_defect_link l where l.defect_id = d.id and l.ref_type = ? and l.ref_id = ?)
-- name: defect.list.whereIteration
 and d.iteration_id = ?
-- name: defect.list.list
select d.id, d.title, d.description, d.module, d.severity, d.priority, d.status, d.assignee, d.reporter, d.environment, d.version, d.work_type as "workType", d.category as category, d.assignee_id as "assigneeId", d.resolution as resolution, d.source as source, d.repro_chance as "reproChance", d.steps as steps, d.expected as expected, d.actual as actual, d.fix_version as "fixVersion", d.due_date as "dueDate", d.tags as tags, d.iteration_id as "iterationId", i.name as "iterationName", p.name as "projectName", s.name as "systemName", d.create_time as "createTime", d.update_time as "updateTime" from m11_defect d left join sys_project_iteration i on i.id = d.iteration_id left join sys_project p on p.id = d.project_id left join sys_system s on s.id = p.system_id
-- name: defect.list.listOrder
 order by d.id desc
-- name: defect.list.count
select count(*) from m11_defect d

-- name: defect.myDefects.list
select d.id, d.title, d.severity, d.priority, d.status, p.id as "projectId", p.slug as "projectSlug", p.name as "projectName", p.system_id as "systemId", d.work_type as "workType" from m11_defect d join sys_project p on p.id = d.project_id where d.is_deleted = 0 and d.status <> 'CLOSED' and p.is_deleted = 0 and d.assignee = ?
-- name: defect.myDefects.access
 and (p.visibility = 'PUBLIC' or exists (select 1 from sys_project_member m where m.project_id = p.id and m.user_id = ?))
-- name: defect.myDefects.listOrder
 order by d.id desc limit 20

-- name: defect.statistics.count
select count(*) from m11_defect where is_deleted = 0 and project_id = ? and work_type = ?
-- name: defect.statistics.byStatus
select status as status, count(*) as count from m11_defect where is_deleted = 0 and project_id = ? and work_type = ? group by status
-- name: defect.statistics.bySeverity
select severity as severity, count(*) as count from m11_defect where is_deleted = 0 and project_id = ? and work_type = ? group by severity

-- name: defect.support.links
select id, ref_type as "refType", ref_id as "refId" from m11_defect_link where defect_id = ? order by id

-- name: defect.transition.updateStatus
update m11_defect set status = ?, update_time = ? where id = ?
-- name: defect.transition.insertTransition
insert into m11_defect_transition (defect_id, from_status, to_status, comment, operator, create_time) values (?, ?, ?, ?, ?, ?)

-- name: defect.unlink.deleteLink
delete from m11_defect_link where id = ? and defect_id = ?

-- name: defect.update.update
update m11_defect set title = ?, description = ?, module = ?, severity = ?, priority = ?, assignee = ?, environment = ?, version = ?, category = ?, assignee_id = ?, resolution = ?, source = ?, repro_chance = ?, steps = ?, expected = ?, actual = ?, fix_version = ?, due_date = ?, tags = ?, update_time = ? where id = ? and is_deleted = 0

-- ===== 首页数据看板（原生报表小组件；插件清单的 dashboard 段按 key 引用）=====

-- name: defect.dashboard.total
select '缺陷总数' as label, count(*) as `value` from m11_defect where is_deleted = 0
-- name: defect.dashboard.byType
select work_type as label, count(*) as `value` from m11_defect where is_deleted = 0 group by work_type order by `value` desc

-- ===== 项目看板（S-143 P3）：`?` 是当前项目 id =====

-- name: defect.projectDashboard.byStatus
select status as label, count(*) as `value` from m11_defect where project_id = ? and is_deleted = 0 group by status order by `value` desc

-- ===== 外部缺陷同步（H-7：GitHub Issues 连接器）=====

-- name: defect.externalConfig.get
select id, `system`, api_base as "apiBase", repo, token, enabled from m11_defect_external_config where id = 1
-- name: defect.externalConfig.insert
insert into m11_defect_external_config (id, `system`, api_base, repo, token, enabled, update_time) values (1, ?, ?, ?, ?, ?, ?)
-- name: defect.externalConfig.update
update m11_defect_external_config set `system` = ?, api_base = ?, repo = ?, token = ?, enabled = ?, update_time = ? where id = 1
-- name: defect.external.link
select defect_id as "defectId", `system`, external_key as "externalKey", external_url as "externalUrl", state from m11_defect_external where defect_id = ?
-- name: defect.external.insert
insert into m11_defect_external (defect_id, `system`, external_key, external_url, state, update_time) values (?, ?, ?, ?, ?, ?)
-- name: defect.external.update
update m11_defect_external set `system` = ?, external_key = ?, external_url = ?, state = ?, update_time = ? where defect_id = ?

-- ===== 缺陷附件（任意格式）=====
-- name: defect.attachment.list
select id, token, filename, content_type as "contentType", size, uploader, create_time as "createTime" from m11_defect_attachment where defect_id = ? order by id desc
-- name: defect.attachment.insert
insert into m11_defect_attachment (defect_id, token, filename, content_type, size, uploader, create_time) values (?, ?, ?, ?, ?, ?, ?)
-- name: defect.attachment.delete
delete from m11_defect_attachment where id = ? and defect_id = ?
