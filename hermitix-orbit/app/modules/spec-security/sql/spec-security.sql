-- spec-security 插件 SQL 目录：代码按 key 引用（ctx.sql("spec-security.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（前导 / 尾随空格是语义的一部分，与基础语句拼接使用）**不要**改动边缘空白。

-- name: spec-security.secCaseList.where
where is_deleted = 0 and project_id = ? and work_type = ?

-- name: spec-security.secCaseList.whereKeyword
 and (name like ? or description like ?)

-- name: spec-security.secCaseList.whereModule
 and module = ?

-- name: spec-security.secCaseList.list
select id, name, description, module, tags, risk_level as "riskLevel", category as category, standard as standard, creator, create_time as "createTime", update_time as "updateTime" from sec_case 

-- name: spec-security.secCaseList.listOrder
 order by id desc

-- name: spec-security.secCaseList.count
select count(*) from sec_case 

-- name: spec-security.secCaseDetail.select
select id, name, description, module, tags, risk_level as "riskLevel", category as category, standard as standard, creator, create_time as "createTime", update_time as "updateTime" from sec_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-security.secCaseCreate.insert
insert into sec_case (project_id, work_type, name, description, module, tags, risk_level, category, standard, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)

-- name: spec-security.secCaseUpdate.exists
select id from sec_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-security.secCaseUpdate.update
update sec_case set name = ?, description = ?, module = ?, tags = ?, risk_level = ?, category = ?, standard = ?, update_time = ? where id = ?

-- name: spec-security.secCaseDelete.delete
update sec_case set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- ===== 首页数据看板 =====

-- name: spec-security.dashboard.count
select '安全用例' as label, count(*) as `value` from sec_case where is_deleted = 0
