-- 诊断插件 SQL 目录：处理器按 key 引用（ctx.sql("diagnosis.*")），源码不含 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾）与基础语句拼接使用，前导 / 尾随空格是语义的一部分，原样保留。

-- name: diagnosis.caseList.insert
insert into diag_case (project_id, work_type, title, symptom, status, tags, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)

-- name: diagnosis.caseList.where
where c.project_id = ? and c.work_type = ? and c.is_deleted = 0

-- name: diagnosis.caseList.whereStatus
 and c.status = ?

-- name: diagnosis.caseList.whereKeyword
 and (c.title like ? or c.symptom like ?)

-- name: diagnosis.caseList.list
select c.id, c.title, c.symptom, c.status, c.tags, c.creator, c.create_time as "createTime", c.update_time as "updateTime", (select count(*) from diag_clue cl where cl.case_id = c.id) as "clueCount" from diag_case c 

-- name: diagnosis.caseList.order
 order by c.update_time desc, c.id desc

-- name: diagnosis.caseItem.select
select id, title, symptom, status, tags, creator, create_time as "createTime", update_time as "updateTime" from diag_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: diagnosis.caseItem.delete
update diag_case set is_deleted = 1, update_time = ? where id = ?

-- name: diagnosis.caseItem.update
update diag_case set title = ?, symptom = ?, status = ?, tags = ?, update_time = ? where id = ?

-- name: diagnosis.clueList.insert
insert into diag_clue (case_id, kind, title, content, create_time) values (?, ?, ?, ?, ?)

-- name: diagnosis.clueList.list
select id, kind, title, content, create_time as "createTime" from diag_clue where case_id = ? order by id

-- name: diagnosis.clueItem.delete
delete from diag_clue where id = ? and case_id = ?

-- name: diagnosis.analyze.case
select id, title, symptom from diag_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: diagnosis.analyze.clues
select kind, title, content from diag_clue where case_id = ? order by id

-- name: diagnosis.analyze.rules
select id, scope, name, keywords, advice from diag_rule where is_deleted = 0 and enabled = 1 order by order_index, id

-- name: diagnosis.ruleList.maxOrder
select coalesce(max(order_index), -1) as m from diag_rule

-- name: diagnosis.ruleList.insert
insert into diag_rule (scope, name, keywords, advice, order_index, enabled, is_deleted) values (?, ?, ?, ?, ?, ?, 0)

-- name: diagnosis.ruleList.list
select id, scope, name, keywords, advice, order_index as "orderIndex", enabled from diag_rule where is_deleted = 0 order by order_index, id

-- name: diagnosis.ruleItem.exists
select id from diag_rule where id = ? and is_deleted = 0

-- name: diagnosis.ruleItem.delete
update diag_rule set is_deleted = 1 where id = ?

-- name: diagnosis.ruleItem.update
update diag_rule set scope = ?, name = ?, keywords = ?, advice = ?, enabled = ? where id = ?

-- name: diagnosis.support.caseExists
select id from diag_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: diagnosis.support.ruleCount
select count(*) as n from diag_rule

-- name: diagnosis.support.ruleInsert
insert into diag_rule (scope, name, keywords, advice, order_index, enabled, is_deleted) values (?, ?, ?, ?, ?, 1, 0)
