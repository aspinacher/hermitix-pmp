-- audit 插件 SQL 目录：代码按 key 引用（ctx.sql("audit.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾，如 .whereKeyword / .listOrder）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。

-- name: audit.auditLogList.where
where 1 = 1
-- name: audit.auditLogList.whereKeyword
 and (username like ? or action like ? or uri like ?)
-- name: audit.auditLogList.list
select id, username, module, action, method, uri, ip, success, duration_ms as "durationMs", detail, create_time as "createTime" from audit_log 
-- name: audit.auditLogList.listOrder
 order by id desc
-- name: audit.auditLogList.count
select count(*) from audit_log 

-- name: audit.auditPurge.delete
delete from audit_log where create_time < ?
-- name: audit.auditPurge.select
select config_value as `value` from sys_config where config_key = ?

-- name: audit.afterRequestHook.insert
insert into audit_log (username, module, action, method, uri, ip, success, duration_ms, detail, create_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- ===== 首页数据看板 =====

-- name: audit.dashboard.activeUsers
select date(create_time) as x, count(distinct username) as y from audit_log where create_time >= ? group by date(create_time) order by date(create_time)
