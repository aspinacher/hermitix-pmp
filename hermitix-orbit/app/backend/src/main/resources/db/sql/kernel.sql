-- 内核 SQL 目录：内核代码按 key 引用（`ctx.sql("kernel.*")` 或 `SqlCatalog.sql("kernel.*")`），
-- 源码里不含任何 SQL 字面量。片段类语句（以空格开头）与基础语句拼接使用，**前导空格是语义的一部分**。

-- ===== sys_config（基础配置）=====
-- name: kernel.config.all
select config_key, config_value from sys_config
-- name: kernel.config.get
select config_value from sys_config where config_key = ?
-- name: kernel.config.update
update sys_config set config_value = ? where config_key = ?
-- name: kernel.config.insert
insert into sys_config (config_key, config_value) values (?, ?)

-- ===== sys_project_config（项目级配置：sys_config 的项目维度版本）=====
-- name: kernel.projectConfig.all
select config_key, config_value from sys_project_config where project_id = ?
-- name: kernel.projectConfig.get
select config_value from sys_project_config where project_id = ? and config_key = ?
-- name: kernel.projectConfig.update
update sys_project_config set config_value = ? where project_id = ? and config_key = ?
-- name: kernel.projectConfig.insert
insert into sys_project_config (project_id, config_key, config_value) values (?, ?, ?)
-- name: kernel.projectConfig.delete
delete from sys_project_config where project_id = ? and config_key = ?

-- ===== sys_menu_config（菜单配置）=====
-- name: kernel.menuConfig.all
select menu_key, title, icon, order_index, visible from sys_menu_config
-- name: kernel.menuConfig.clear
delete from sys_menu_config
-- name: kernel.menuConfig.insert
insert into sys_menu_config (menu_key, title, icon, order_index, visible) values (?, ?, ?, ?, ?)

-- ===== sys_layout_scheme（布局方案：布局＝数据）=====
-- name: kernel.layoutScheme.all
select id, code, name, client, scope, owner, payload, is_default as "isDefault", builtin, create_time as "createTime", update_time as "updateTime"
from sys_layout_scheme order by scope, id
-- name: kernel.layoutScheme.byId
select id, code, name, client, scope, owner, payload, is_default as "isDefault", builtin, create_time as "createTime", update_time as "updateTime"
from sys_layout_scheme where id = ?
-- name: kernel.layoutScheme.byCode
select id, code, name, client, scope, owner, payload, is_default as "isDefault", builtin, create_time as "createTime", update_time as "updateTime"
from sys_layout_scheme where code = ?
-- name: kernel.layoutScheme.byScope
select id, code, name, client, scope, owner, payload, is_default as "isDefault", builtin, create_time as "createTime", update_time as "updateTime"
from sys_layout_scheme where scope = ? and client = ? and is_default = 1
-- name: kernel.layoutScheme.byOwner
select id, code, name, client, scope, owner, payload, is_default as "isDefault", builtin, create_time as "createTime", update_time as "updateTime"
from sys_layout_scheme where scope = ? and client = ? and owner = ? and is_default = 1
-- name: kernel.layoutScheme.insert
insert into sys_layout_scheme (code, name, client, scope, owner, payload, is_default, builtin, create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: kernel.layoutScheme.update
update sys_layout_scheme set name = ?, payload = ?, update_time = ? where id = ?
-- name: kernel.layoutScheme.setDefault
update sys_layout_scheme set is_default = ?, update_time = ? where id = ?
-- name: kernel.layoutScheme.clearDefaults
-- owner 用 coalesce 归一：PLATFORM 档 owner 为 NULL，而 `owner = NULL` 恒为 UNKNOWN → 一条都清不掉，
-- 库里会同时存在多个 is_default=1 的 PLATFORM 行，「每档唯一默认」就破了。
-- 归一成空串后，PLATFORM 档传 ''，其余档传 'user:12' / 'project:3' / 'role:ADMIN'，两种都能对上。
update sys_layout_scheme set is_default = 0, update_time = ? where scope = ? and client = ? and coalesce(owner, '') = ?
-- name: kernel.layoutScheme.delete
delete from sys_layout_scheme where id = ?

-- ===== sys_login_attempt（登录失败锁定）=====

-- ===== sys_user（用户）=====

-- ===== sys_user_totp（二步验证）=====

-- ===== 权限 / 项目角色 =====
-- name: kernel.rolePermission.all
select role_code as "roleCode", permission_code as "permissionCode" from sys_role_permission
-- name: kernel.projectRolePermission.byRole
select permission_code as "permissionCode" from sys_project_role_permission where role_code = ?
-- name: kernel.projectRole.codes
select code from sys_project_role order by builtin desc, id

-- name: kernel.system.where.base
where s.is_deleted = 0
-- name: kernel.system.where.keyword
 and (s.name like ? or s.code like ?)
-- name: kernel.system.list.head
select s.id, s.name, s.code, s.description, s.status, s.owner_id as "ownerId", (select count(*) from sys_project p where p.system_id = s.id and p.is_deleted = 0) as "projectCount", s.create_time as "createTime", s.update_time as "updateTime" from sys_system s 
-- name: kernel.system.list.tail
 order by s.id desc
-- name: kernel.system.count.head
select count(*) from sys_system s 
-- name: kernel.dbcheck.test_case
-- S-15 受控只读口：冒烟「落表校验」按 id 回查**有效行**（带 is_deleted = 0——软删后查不到才算对）。
-- 表名单是裁决定死的 4 张核心写接口表（2026-10-30 §10 / 2026-11-06 内核边界），白名单外的表由端点拒绝。
-- **不复用** test_case / defect / spec-performance 各自的 SQL key（S-158：目录不跨源共用）——
-- 平台自检口对同一物理表另写只读语句；表名迁移（如 S-142 的 perf_scenario* → perf_script*）时同步改这里。
select * from test_case where id = ? and is_deleted = 0

-- name: kernel.dbcheck.defect
select * from defect where id = ? and is_deleted = 0

-- name: kernel.dbcheck.perf_scenario
select * from perf_scenario where id = ? and is_deleted = 0

-- name: kernel.dbcheck.perf_execution
-- 注：perf_execution **尚无软删列**（S-155 余项——「记录」的软删口径待 S-156 统一），按 id 直接回查；
-- S-156 落地后此处补 is_deleted = 0，与其余三张保持同口径。
select * from perf_execution where id = ?

-- name: kernel.project.where.base
 where p.is_deleted = 0
-- name: kernel.project.where.visible
 where p.is_deleted = 0 and (p.visibility = ? or exists (select 1 from sys_project_member m where m.project_id = p.id and m.user_id = ?))
-- name: kernel.project.where.keyword
-- S-48：关键词同时匹配 **项目名 / 项目标识 slug / 系统名 / 系统 code**。
-- 切换器下拉显示「项目名（系统名）」，用户按系统名搜不到就是这条缺的（原名/slug 两路）。
-- 依赖 head 里的 `left join sys_system s`（两个调用方的 head 都带）。
 and (p.name like ? or p.slug like ? or s.name like ? or s.code like ?)
-- name: kernel.project.where.status
 and p.status = ?
-- name: kernel.project.where.systemId
 and p.system_id = ?
-- name: kernel.project.where.visibility
 and p.visibility = ?
-- name: kernel.project.list.head
select p.id, p.name, p.slug, p.description, p.visibility, p.system_id as "systemId", s.name as "systemName", p.owner_id as "ownerId", p.status, (select count(*) from sys_project_member m where m.project_id = p.id) as "memberCount", p.create_time as "createTime", p.update_time as "updateTime" from sys_project p left join sys_system s on s.id = p.system_id 
-- name: kernel.project.list.tail
 order by p.id desc
-- name: kernel.project.count.head
-- S-48：带上 sys_system 的 join——关键词 where 现在会引用 `s.name` / `s.code`，
-- 计数查询若不带 join 会因未知表别名而炸（两处调用方共用本 key）。
select count(*) from sys_project p left join sys_system s on s.id = p.system_id
-- name: kernel.project.mine.head
select p.id, p.slug, p.name, p.visibility, p.system_id as "systemId", s.name as "systemName" from sys_project p left join sys_system s on s.id = p.system_id 
-- name: kernel.project.mine.tail
 order by s.id, p.id
-- name: kernel.project.sort.name
-- S-48：排序片段**白名单**——`sort` 参数只能在 Java 侧映射到这几条固定片段之一，
-- 绝不把用户串拼进 order by（那样就是注入口子）。
 order by p.name, p.id
-- name: kernel.project.sort.created
 order by p.id desc
-- name: kernel.project.sort.updated
 order by p.update_time desc, p.id desc

-- name: kernel.projectMember.rolesIn.head
select project_id, project_role from sys_project_member where user_id = ? and project_id in (
-- name: kernel.projectMember.rolesIn.tail
)

-- name: kernel.user.where.enabled
where enabled = 1
-- name: kernel.user.where.keyword
 and (username like ? or nickname like ?)
-- name: kernel.user.options.head
select id, username, nickname from sys_user 
-- name: kernel.user.options.tail
 order by id limit 20

-- name: kernel.metric.users.enabled
select count(*) from sys_user where enabled = 1
-- name: kernel.metric.users.disabled
select count(*) from sys_user where enabled = 0
-- name: kernel.metric.projects
select count(*) from sys_project where is_deleted = 0




-- ===== 首页数据看板（原生报表小组件）=====
-- 内核自己贡献两个维度：平台资源总览（计数）+ 近 30 天新增用户（按日趋势）。
-- 业务维度（用例 / 缺陷 / 执行 / 活跃）由各插件在自己的 sql/*.sql 里贡献（见 plugin.json 的 dashboard 段）。
-- `days` 型语句用 `?` 接「近 N 天」的截止日期（由调用方算出后传入，避开各方言 now() 差异）。

-- name: kernel.projectDashboard.members
select '项目成员' as label, count(*) as `value` from sys_project_member where project_id = ?
-- name: kernel.dashboard.resources
select '用户' as label, count(*) as `value` from sys_user
union all select '项目', count(*) from sys_project where is_deleted = 0
union all select '系统', count(*) from sys_system where is_deleted = 0
union all select '项目成员', count(*) from sys_project_member
-- name: kernel.dashboard.newUsers
select date(create_time) as x, count(*) as y from sys_user where create_time >= ? group by date(create_time) order by date(create_time)

-- ===== 定时任务「上次触发」水位（TaskScheduler 持久化）=====

-- name: kernel.scheduledRun.get
select last_fire from sys_scheduled_run where task_key = ?
-- name: kernel.scheduledRun.insert
insert into sys_scheduled_run (task_key, last_fire) values (?, ?)
-- name: kernel.scheduledRun.update
update sys_scheduled_run set last_fire = ? where task_key = ?
-- name: kernel.schedulerLease.acquire
update sys_scheduler_lease set owner = ?, expire_time = ? where name = ? and (owner = ? or expire_time < ?)
-- name: kernel.schedulerLease.insert
insert into sys_scheduler_lease (name, owner, expire_time) values (?, ?, ?)

-- ===== 测试流程规范：规范档（pm_policy_profile）=====

-- name: kernel.policyProfile.list
select id, scope, project_id, work_type, name, enabled, create_time, update_time from pm_policy_profile
-- name: kernel.policyProfile.where
 where 1 = 1
-- name: kernel.policyProfile.whereProject
 and (project_id = ? or project_id is null)
-- name: kernel.policyProfile.whereKeyword
 and (name like ?)
-- name: kernel.policyProfile.listOrder
 order by id desc
-- name: kernel.policyProfile.count
select count(*) from pm_policy_profile
-- name: kernel.policyProfile.insert
insert into pm_policy_profile (scope, project_id, work_type, name, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?)
-- name: kernel.policyProfile.update
update pm_policy_profile set scope = ?, project_id = ?, work_type = ?, name = ?, enabled = ?, update_time = ? where id = ?
-- name: kernel.policyProfile.delete
delete from pm_policy_profile where id = ?

-- ===== 测试流程规范：规则（pm_policy_rule）=====

-- name: kernel.policyRule.list
select id, profile_id, code, type, target, predicate, params, strictness, message, doc_url, enabled, create_time, update_time from pm_policy_rule
-- name: kernel.policyRule.where
 where 1 = 1
-- name: kernel.policyRule.whereProfile
 and profile_id = ?
-- name: kernel.policyRule.whereKeyword
 and (code like ? or message like ?)
-- name: kernel.policyRule.listOrder
 order by id desc
-- name: kernel.policyRule.count
select count(*) from pm_policy_rule
-- name: kernel.policyRule.insert
insert into pm_policy_rule (profile_id, code, type, target, predicate, params, strictness, message, doc_url, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: kernel.policyRule.update
update pm_policy_rule set profile_id = ?, code = ?, type = ?, target = ?, predicate = ?, params = ?, strictness = ?, message = ?, doc_url = ?, enabled = ?, update_time = ? where id = ?
-- name: kernel.policyRule.delete
delete from pm_policy_rule where id = ? and profile_id = ?

-- ===== 测试流程规范：违规留痕（pm_policy_violation）=====

-- name: kernel.policyViolation.list
select id, rule_code, subject, subject_id, action, outcome, user_id, project_id, work_type, detail, create_time from pm_policy_violation
-- name: kernel.policyViolation.where
 where 1 = 1
-- name: kernel.policyViolation.whereKeyword
 and (rule_code like ? or detail like ?)
-- name: kernel.policyViolation.listOrder
 order by create_time desc, id desc
-- name: kernel.policyViolation.count
select count(*) from pm_policy_violation
-- name: kernel.policyViolation.insert
insert into pm_policy_violation (rule_code, subject, subject_id, action, outcome, user_id, project_id, work_type, detail, create_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- ===== 测试流程规范：生效规则（全局档 ∩ 项目档，按 code 合并取更严，在 PolicyEngine 里合并）=====

-- name: policy.rule.listEffective
select r.code, r.type, r.target, r.predicate, r.params, r.strictness, r.message, r.doc_url
from pm_policy_rule r
join pm_policy_profile p on r.profile_id = p.id
where r.enabled = 1 and p.enabled = 1
  and (p.scope = 'GLOBAL' or (p.scope = 'PROJECT' and p.project_id = ? and (p.work_type is null or p.work_type = ?)))

-- ===== me_message（站内消息中心，S-79：写入方唯一＝NotifyKit）=====
-- name: kernel.meMessage.list.head
select id, category, title, body, target_type as "targetType", target_id as "targetId",
       project_id as "projectId", work_type as "workType", read_at as "readAt", create_time as "createTime"
from me_message where recipient_id = ?
-- name: kernel.meMessage.list.unreadWhere
 and read_at is null
-- name: kernel.meMessage.list.tail
 order by create_time desc, id desc
-- name: kernel.meMessage.count.head
select count(*) from me_message where recipient_id = ?

-- ===== me_message_pref（通知偏好，S-79：用户 × 类别）=====

-- ── 工作类型取值集（S-86 P0 数据化）：真源表 sys_work_type；ProjectResolver.WORK_TYPES 为兜底 ──
-- name: sys.workType.countAll
select count(1) as c from sys_work_type
-- name: sys.workType.listEnabled
select code, name, icon, category, entry_path as "entryPath", order_index as "orderIndex" from sys_work_type where enabled = 1 order by order_index, code
-- name: sys.workType.enabledByCode
select code from sys_work_type where code = ? and enabled = 1
-- name: sys.workType.insert
insert into sys_work_type (code, name, icon, category, entry_path, order_index, enabled) values (?, ?, ?, ?, ?, ?, ?)
