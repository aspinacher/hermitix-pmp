-- spec-automation 插件 SQL 目录：代码按 key 引用（ctx.sql("spec-automation.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（前导 / 尾随空格是语义的一部分，与基础语句拼接使用）**不要**改动边缘空白。

-- name: spec-automation.scriptList.where
where is_deleted = 0 and project_id = ? and work_type = ?

-- name: spec-automation.scriptList.whereKeyword
 and (name like ? or description like ?)

-- name: spec-automation.scriptList.whereModule
 and module = ?

-- name: spec-automation.scriptList.list
select id, name, description, module, tags, framework as framework, repo_path as "repoPath", entry as entry, creator, create_time as "createTime", update_time as "updateTime" from auto_script 

-- name: spec-automation.scriptList.listOrder
 order by id desc

-- name: spec-automation.scriptList.count
select count(*) from auto_script 

-- name: spec-automation.scriptDetail.select
select id, name, description, module, tags, framework as framework, repo_path as "repoPath", entry as entry, creator, create_time as "createTime", update_time as "updateTime" from auto_script where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-automation.scriptCreate.insert
insert into auto_script (project_id, work_type, name, description, module, tags, framework, repo_path, entry, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)

-- name: spec-automation.scriptUpdate.exists
select id from auto_script where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-automation.scriptUpdate.update
update auto_script set name = ?, description = ?, module = ?, tags = ?, framework = ?, repo_path = ?, entry = ?, update_time = ? where id = ?

-- name: spec-automation.scriptDelete.delete
update auto_script set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- ===== 首页数据看板 =====

-- name: spec-automation.dashboard.count
select '自动化脚本' as label, count(*) as `value` from auto_script where is_deleted = 0
