-- 混沌演练（S-147 P1）：演练场景 / 场景目标 / 故障模板库。
-- 数据化，不硬编码：故障类型与默认稳态假设都在 chaos_fault_template 里；
-- 演练场景只做「定义」，不真注入（dry-run 只校验目标可达 + 参数合法 + 稳态可采）。
-- 建表只建不改；两方言只差类型声明（见 chaos.sql mapper 同名）。

-- name: chaos.scenario.list
select s.id, s.name, s.description, s.fault_type as "faultType", s.inject_params as "injectParams",
       s.steady_state as "steadyState", s.blast_radius as "blastRadius",
       s.enabled, s.creator, s.create_time as "createTime", s.update_time as "updateTime",
       (select count(*) from chaos_scenario_target t where t.scenario_id = s.id and t.is_deleted = 0) as "targetCount"
from chaos_scenario s
where s.project_id = ? and s.work_type = ? and s.is_deleted = 0
order by s.id desc
-- name: chaos.scenario.get
-- 带 project_id / work_type 回来：详情接口据此判「不属于当前工作空间」→ 1003（而非 1004）。
select id, project_id as "projectId", work_type as "workType", name, description,
       fault_type as "faultType", target_type as "targetType", target_ids as "targetIds",
       inject_params as "injectParams", steady_state as "steadyState", blast_radius as "blastRadius",
       enabled, creator, create_time as "createTime", update_time as "updateTime"
from chaos_scenario where id = ? and is_deleted = 0
-- name: chaos.scenario.exists
select id from chaos_scenario where id = ? and is_deleted = 0
-- 按名查重（S-173）：同项目 × 工作类型内是否已有同名场景。excludeId 给编辑时排除自己。
-- name: chaos.scenario.countName
select count(1) as c from chaos_scenario
 where project_id = ? and work_type = ? and name = ? and id <> ? and is_deleted = 0
-- name: chaos.scenario.insert
insert into chaos_scenario (project_id, work_type, name, description, fault_type, target_type,
                            target_ids, inject_params, steady_state, blast_radius,
                            enabled, creator, create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: chaos.scenario.update
-- 归属写进 WHERE（循 PolicyRuleDelete 先例）：只有「本场景且属于当前工作空间」才改得动。
update chaos_scenario set name = ?, description = ?, fault_type = ?, target_type = ?,
                          target_ids = ?, inject_params = ?, steady_state = ?,
                          blast_radius = ?, enabled = ?, update_time = ?
where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: chaos.scenario.delete
-- 软删**同时改写 name** 释放唯一键（S-173 + S-149 口径，循 ScenarioDelete）：唯一键含 is_deleted
-- 本已让软删行不占键，但改名更稳（也防「删同名再建」在任何边界条件下撞键）。
-- 用 concat 不用 `||`（MySQL 里 `||` 是逻辑或）。
update chaos_scenario set is_deleted = 1, name = concat(name, '#deleted#', id), update_time = ?
where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: chaos.target.list
select t.id, t.scenario_id as "scenarioId", t.target_type as "targetType", t.target_id as "targetId",
       t.target_name as "targetName", t.create_time as "createTime"
from chaos_scenario_target t
where t.scenario_id = ? and t.is_deleted = 0
order by t.id
-- name: chaos.target.insert
insert into chaos_scenario_target (scenario_id, target_type, target_id, target_name, create_time, is_deleted)
values (?, ?, ?, ?, ?, 0)
-- name: chaos.target.deleteByScenario
update chaos_scenario_target set is_deleted = 1 where scenario_id = ?

-- name: chaos.faultTemplate.list
select id, fault_type as "faultType", fault_name as "faultName", param_schema as "paramSchema",
       default_steady_state as "defaultSteadyState", description, enabled, creator,
       create_time as "createTime", update_time as "updateTime"
from chaos_fault_template
where is_deleted = 0
order by id
-- name: chaos.faultTemplate.exists
select id from chaos_fault_template where id = ? and is_deleted = 0
-- name: chaos.faultTemplate.existsByType
select id from chaos_fault_template where fault_type = ? and is_deleted = 0
-- name: chaos.faultTemplate.get
select id, fault_type as "faultType", fault_name as "faultName", param_schema as "paramSchema",
       default_steady_state as "defaultSteadyState", description, enabled, creator,
       create_time as "createTime", update_time as "updateTime"
from chaos_fault_template where id = ? and is_deleted = 0
-- name: chaos.faultTemplate.insert
insert into chaos_fault_template (fault_type, fault_name, param_schema,
                                  default_steady_state, description, enabled, creator,
                                  create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: chaos.faultTemplate.update
update chaos_fault_template set fault_type = ?, fault_name = ?, param_schema = ?,
                                default_steady_state = ?, description = ?, enabled = ?,
                                update_time = ? where id = ? and is_deleted = 0
-- name: chaos.faultTemplate.delete
-- 软删时把 fault_type 改名（S-40/S-164）：唯一键 uk_chaos_fault_template_type(fault_type) 不含 is_deleted，
-- 不改名则该故障类型删过一次就再也建不回来（且删除后本就不该再被场景引用）。原类型名留在 description 里备查。
--
-- **先写 description 再改 fault_type**：MySQL 同一 SET 内按从左到右求值，且读到的已是**更新后**的值
-- （实测：倒序写会把「原故障类型」记成改名后的值）。顺序反了就记不住原名。
update chaos_fault_template set description = concat(coalesce(description, ''), ' [原故障类型：', fault_type, ']'),
                                 fault_type = concat(fault_type, '#deleted-', id),
                                 is_deleted = 1, update_time = ? where id = ?
