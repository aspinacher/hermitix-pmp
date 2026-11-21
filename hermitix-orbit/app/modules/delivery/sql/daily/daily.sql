-- daily 插件 SQL 目录：代码按 key 引用（ctx.sql("daily.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（.where* / .listOrder，以空格开头）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。

-- name: daily.item.exists
select id from daily_report where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: daily.item.softDelete
update daily_report set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- name: daily.item.update
update daily_report set kind = ?, period = ?, title = ?, done = ?, plan = ?, risk = ?, content = ?, update_time = ? where id = ?

-- name: daily.list.insert
insert into daily_report (project_id, work_type, kind, period, title, done, plan, risk, content, author, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: daily.list.where
where project_id = ? and work_type = ? and is_deleted = 0
-- name: daily.list.whereKind
 and kind = ?
-- name: daily.list.wherePeriod
 and period = ?
-- name: daily.list.whereAuthor
 and author = ?
-- name: daily.list.list
select id, kind, period, title, done, plan, risk, content, author, create_time as "createTime", update_time as "updateTime" from daily_report 
-- name: daily.list.listOrder
 order by period desc, id desc
