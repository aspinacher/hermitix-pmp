-- lifecycle 域 SQL（LC-06 风险与变更登记）——key 前缀 risk. / change.，避让 lc.sql 既有键

-- name: risk.list
select id, project_id as "projectId", description, level, status,
       mitigation, close_note as "closeNote", creator,
       create_time as "createTime", modify_time as "modifyTime"
from lc_risk where project_id = ? order by id desc

-- name: risk.get
select id, project_id as "projectId", description, level, status,
       mitigation, close_note as "closeNote", creator,
       create_time as "createTime", modify_time as "modifyTime"
from lc_risk where id = ? and project_id = ?

-- name: risk.insert
insert into lc_risk (project_id, description, level, status, mitigation, creator, create_time, modify_time)
values (?, ?, ?, 'OPEN', ?, ?, ?, ?)

-- name: risk.update
update lc_risk set level = ?, status = ?, mitigation = ?, close_note = ?, modify_time = ?
where id = ? and project_id = ?

-- ---------- LC-06 变更登记 ----------

-- name: change.list
select id, project_id as "projectId", code, content, impact_text as "impactText",
       conclusion, reviewer, ref_requirement_id as "refRequirementId",
       create_time as "createTime"
from lc_change where project_id = ? order by id desc

-- name: change.get
select id, project_id as "projectId", code, content, impact_text as "impactText",
       conclusion, reviewer, ref_requirement_id as "refRequirementId",
       create_time as "createTime"
from lc_change where id = ? and project_id = ?

-- name: change.nextCode
select count(1) + 1 as "next" from lc_change where project_id = ?

-- name: change.insert
insert into lc_change (project_id, code, content, impact_text, conclusion, reviewer, ref_requirement_id, create_time)
values (?, ?, ?, ?, 'PENDING', ?, ?, ?)

-- name: change.update
update lc_change set conclusion = ?, reviewer = ?
where id = ? and project_id = ? and conclusion = 'PENDING'
