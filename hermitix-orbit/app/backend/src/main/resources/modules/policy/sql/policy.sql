-- 测试流程规范治理（policy 插件域）：三表 DDL 在本插件 db/migration/V1__init.sql（T-17b 迁移）。
-- 内核 PolicyEngine 经本源读生效规则；插件未装载＝键未登记＝查无规则＝放行（语义自洽）。
-- 键体逐字保留原 kernel.sql 内容（含 where/order 片段的前导空格——运行时 list+where+order 拼接依赖）。
-- name: policy.profile.list
select id, scope, project_id, work_type, name, enabled, create_time, update_time from pm_policy_profile

-- name: policy.profile.where
 where 1 = 1

-- name: policy.profile.whereProject
 and (project_id = ? or project_id is null)

-- name: policy.profile.whereKeyword
 and (name like ?)

-- name: policy.profile.listOrder
 order by id desc

-- name: policy.profile.count
select count(*) from pm_policy_profile

-- name: policy.profile.insert
insert into pm_policy_profile (scope, project_id, work_type, name, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?)

-- name: policy.profile.update
update pm_policy_profile set scope = ?, project_id = ?, work_type = ?, name = ?, enabled = ?, update_time = ? where id = ?

-- name: policy.profile.delete
delete from pm_policy_profile where id = ?

-- name: policy.rule.list
select id, profile_id, code, type, target, predicate, params, strictness, message, doc_url, enabled, create_time, update_time from pm_policy_rule

-- name: policy.rule.where
 where 1 = 1

-- name: policy.rule.whereProfile
 and profile_id = ?

-- name: policy.rule.whereKeyword
 and (code like ? or message like ?)

-- name: policy.rule.listOrder
 order by id desc

-- name: policy.rule.count
select count(*) from pm_policy_rule

-- name: policy.rule.insert
insert into pm_policy_rule (profile_id, code, type, target, predicate, params, strictness, message, doc_url, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: policy.rule.update
update pm_policy_rule set profile_id = ?, code = ?, type = ?, target = ?, predicate = ?, params = ?, strictness = ?, message = ?, doc_url = ?, enabled = ?, update_time = ? where id = ?

-- name: policy.rule.delete
delete from pm_policy_rule where id = ? and profile_id = ?

-- name: policy.violation.list
select id, rule_code, subject, subject_id, action, outcome, user_id, project_id, work_type, detail, create_time from pm_policy_violation

-- name: policy.violation.where
 where 1 = 1

-- name: policy.violation.whereKeyword
 and (rule_code like ? or detail like ?)

-- name: policy.violation.listOrder
 order by create_time desc, id desc

-- name: policy.violation.count
select count(*) from pm_policy_violation

-- name: policy.violation.insert
insert into pm_policy_violation (rule_code, subject, subject_id, action, outcome, user_id, project_id, work_type, detail, create_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: policy.rule.listEffective
select r.code, r.type, r.target, r.predicate, r.params, r.strictness, r.message, r.doc_url
from pm_policy_rule r
join pm_policy_profile p on r.profile_id = p.id
where r.enabled = 1 and p.enabled = 1
  and (p.scope = 'GLOBAL' or (p.scope = 'PROJECT' and p.project_id = ? and (p.work_type is null or p.work_type = ?)))

