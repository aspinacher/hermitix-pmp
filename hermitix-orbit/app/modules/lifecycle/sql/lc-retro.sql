-- lifecycle 域 SQL（LC-10 复盘报告）——key 前缀 retro. / retroItem. / retroRef.，避让 lc.sql 既有键
-- retroItem.update / retroRef.delete / retroRef.deleteAll 本期未在 module.json 登记路由，先就位
-- （口径同 duty.delete）：行动项状态单点流转与素材摘挂，后续补路由即可用。

-- name: retro.list
select id, project_id as "projectId", title, held_date as "heldDate",
       data_snapshot as "dataSnapshot", creator, create_time as "createTime"
from lc_retro where project_id = ? order by id desc

-- name: retro.get
select id, project_id as "projectId", title, held_date as "heldDate",
       data_snapshot as "dataSnapshot", creator, create_time as "createTime"
from lc_retro where id = ? and project_id = ?

-- name: retro.insert
insert into lc_retro (project_id, title, held_date, data_snapshot, creator, create_time)
values (?, ?, ?, ?, ?, ?)

-- name: retro.update
update lc_retro set title = ?, held_date = ?
where id = ? and project_id = ?

-- ---------- LC-10 三栏条目（GOOD|IMPROVE|ACTION，列表按 kind 分组序） ----------

-- name: retroItem.list
select id, retro_id as "retroId", kind, text, owner, due_date as "dueDate", status
from lc_retro_item
where retro_id = ?
order by case kind when 'GOOD' then 0 when 'IMPROVE' then 1 else 2 end, id

-- name: retroItem.deleteAll
delete from lc_retro_item where retro_id = ?

-- name: retroItem.insert
insert into lc_retro_item (retro_id, kind, text, owner, due_date, status)
values (?, ?, ?, ?, ?, ?)

-- name: retroItem.update
update lc_retro_item set status = ?
where id = ? and retro_id = ?

-- ---------- LC-10 素材挂接（EVENT|RISK|CHANGE，(retro_id, ref_type, ref_id) 唯一） ----------

-- name: retroRef.list
select id, retro_id as "retroId", ref_type as "refType", ref_id as "refId"
from lc_retro_ref where retro_id = ? order by id

-- name: retroRef.insert
insert into lc_retro_ref (retro_id, ref_type, ref_id)
values (?, ?, ?)

-- name: retroRef.delete
delete from lc_retro_ref where id = ? and retro_id = ?

-- name: retroRef.deleteAll
delete from lc_retro_ref where retro_id = ?

-- ---------- LC-10 快照聚合（四计数子查询；defect 为 delivery 域跨域只读 count，失败由 handler 回 null） ----------

-- name: retro.snapshotAgg
select
    (select count(*) from m11_defect where project_id = ? and is_deleted = 0) as "defectTotal",
    (select count(*) from lc_event where project_id = ?) as "eventTotal",
    (select case when count(*) = 0 then null
                 else round(sum(case when status = 'CLOSED' then 1 else 0 end) * 1.0 / count(*), 4) end
     from lc_risk where project_id = ?) as "riskCloseRate",
    (select coalesce(sum(t.hours), 0) from lc_timesheet t
     join lc_sprint sp on sp.id = t.sprint_id where sp.project_id = ?) as "hoursTotal"
