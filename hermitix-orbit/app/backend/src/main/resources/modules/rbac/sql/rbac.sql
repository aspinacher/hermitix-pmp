-- rbac 插件 SQL 目录：代码按 key 引用（ctx.sql("rbac.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾，如 .whereKeyword / .listOrder / .rolesTail）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。
-- 跨处理器**逐字节相同**的语句共用一个 key（.department.existsByName / .department.nameById / .role.selectById / .rolePermission.deleteByRoleCode / .userRole.deleteByUserId / .user.existsById / .userRole.countAdminForUser / .userRole.countAdminTotal）。

-- name: rbac.department.existsByName
select id from sys_department where name = ?
-- name: rbac.department.nameById
select name from sys_department where id = ?
-- name: rbac.departmentCreate.insert
insert into sys_department (name, description, sort_order, create_time, update_time) values (?, ?, ?, ?, ?)
-- name: rbac.departmentDelete.count
select count(*) from sys_user where department = ?
-- name: rbac.departmentDelete.delete
delete from sys_department where id = ?
-- name: rbac.departmentList.list
select d.id, d.name, d.description, d.sort_order as "sortOrder", coalesce(c.cnt, 0) as "userCount", d.update_time as "updateTime" from sys_department d left join (select department, count(*) as cnt from sys_user group by department) c on c.department = d.name order by d.sort_order, d.id
-- name: rbac.departmentOptions.list
select name from sys_department order by sort_order, id
-- name: rbac.departmentUpdate.update
update sys_department set name = ?, description = ?, sort_order = ?, update_time = ? where id = ?
-- name: rbac.departmentUpdate.updateUsers
update sys_user set department = ? where department = ?

-- name: rbac.role.selectById
select id, code, builtin from sys_role where id = ?
-- name: rbac.roleCreate.exists
select id from sys_role where code = ?
-- name: rbac.roleCreate.insert
insert into sys_role (code, name, description, builtin) values (?, ?, ?, 0)
-- name: rbac.roleDelete.deleteUserRole
delete from sys_user_role where role_code = ?
-- name: rbac.roleDelete.delete
delete from sys_role where id = ?
-- name: rbac.rolePermission.deleteByRoleCode
delete from sys_role_permission where role_code = ?
-- name: rbac.grantPermissions.insert
insert into sys_role_permission (role_code, permission_code) values (?, ?)
-- name: rbac.roleList.list
select id, code, name, description, builtin from sys_role order by id
-- name: rbac.roleList.permissions
select role_code as "roleCode", permission_code as "permissionCode" from sys_role_permission
-- name: rbac.roleList.userCounts
select role_code as "roleCode", count(*) as cnt from sys_user_role group by role_code
-- name: rbac.roleUpdate.update
update sys_role set name = ?, description = ? where id = ?

-- name: rbac.user.existsById
select id from sys_user where id = ?
-- name: rbac.userCreate.exists
select id from sys_user where username = ?
-- name: rbac.userCreate.insert
insert into sys_user (username, password, nickname, email, phone, department, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, 1, ?, ?)
-- name: rbac.userDelete.delete
delete from sys_user where id = ?
-- name: rbac.userRole.deleteByUserId
delete from sys_user_role where user_id = ?
-- name: rbac.rbacSupport.insert
insert into sys_user_role (user_id, role_code) values (?, ?)
-- name: rbac.userRole.countAdminForUser
select count(*) from sys_user_role where user_id = ? and role_code = 'ADMIN'
-- name: rbac.userRole.countAdminTotal
select count(*) from sys_user_role where role_code = 'ADMIN'
-- name: rbac.userDetail.select
select id, username, nickname, email, phone, department, enabled, create_time as "createTime", update_time as "updateTime" from sys_user where id = ?
-- name: rbac.userDetail.roles
select ur.role_code as "roleCode", r.name as "roleName" from sys_user_role ur left join sys_role r on r.code = ur.role_code where ur.user_id = ?
-- name: rbac.userUpdate.update
update sys_user set nickname = ?, email = ?, phone = ?, department = ?, update_time = ? where id = ?
-- name: rbac.resetPassword.update
update sys_user set password = ?, token_epoch = ?, update_time = ? where id = ?

-- name: rbac.userList.where
where 1 = 1
-- name: rbac.userList.whereKeyword
 and (u.username like ? or u.nickname like ?)
-- name: rbac.userList.list
select u.id, u.username, u.nickname, u.email, u.phone, u.department, u.enabled, u.create_time as "createTime" from sys_user u 
-- name: rbac.userList.listOrder
 order by u.id
-- name: rbac.userList.count
select count(*) from sys_user u 
-- name: rbac.userList.roles
select ur.user_id as "userId", ur.role_code as "roleCode", r.name as "roleName" from sys_user_role ur left join sys_role r on r.code = ur.role_code where ur.user_id in (
-- name: rbac.userList.rolesTail
)
