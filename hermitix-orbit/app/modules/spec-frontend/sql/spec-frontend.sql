-- spec-frontend 插件 SQL 目录：代码按 key 引用（ctx.sql("spec-frontend.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（前导 / 尾随空格是语义的一部分，与基础语句拼接使用）**不要**改动边缘空白。

-- name: spec-frontend.feCaseList.where
where is_deleted = 0 and project_id = ? and work_type = ?

-- name: spec-frontend.feCaseList.whereKeyword
 and (name like ? or description like ?)

-- name: spec-frontend.feCaseList.whereModule
 and module = ?

-- name: spec-frontend.feCaseList.list
select id, name, description, module, tags, browser as browser, page_path as "pagePath", viewport as viewport, creator, create_time as "createTime", update_time as "updateTime" from fe_case 

-- name: spec-frontend.feCaseList.listOrder
 order by id desc

-- name: spec-frontend.feCaseList.count
select count(*) from fe_case 

-- name: spec-frontend.feCaseDetail.select
select id, name, description, module, tags, browser as browser, page_path as "pagePath", viewport as viewport, creator, create_time as "createTime", update_time as "updateTime" from fe_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-frontend.feCaseCreate.insert
insert into fe_case (project_id, work_type, name, description, module, tags, browser, page_path, viewport, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)

-- name: spec-frontend.feCaseUpdate.exists
select id from fe_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: spec-frontend.feCaseUpdate.update
update fe_case set name = ?, description = ?, module = ?, tags = ?, browser = ?, page_path = ?, viewport = ?, update_time = ? where id = ?

-- name: spec-frontend.feCaseDelete.delete
update fe_case set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- ===== 首页数据看板 =====

-- name: spec-frontend.dashboard.count
select '前端用例' as label, count(*) as `value` from fe_case where is_deleted = 0
