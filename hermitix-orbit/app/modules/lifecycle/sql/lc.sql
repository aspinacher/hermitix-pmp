-- lifecycle 域 SQL（LC-01 立项单与合同里程碑）

-- name: charter.list
select c.id, c.title, c.customer, c.contract_no as "contractNo", c.start_date as "startDate", c.end_date as "endDate",
       c.status, c.creator, c.create_time as "createTime",
       (select count(1) from lc_milestone m where m.charter_id = c.id) as "milestoneTotal",
       (select count(1) from lc_milestone m where m.charter_id = c.id and m.status = 'MET') as "milestoneMet"
from lc_charter c
where c.project_id = ?
order by c.id desc

-- name: charter.get
select id, project_id as "projectId", title, customer, contract_no as "contractNo",
       start_date as "startDate", end_date as "endDate", goal_text as "goalText",
       status, creator, create_time as "createTime", modify_time as "modifyTime"
from lc_charter where id = ? and project_id = ?

-- name: charter.insert
insert into lc_charter (project_id, title, customer, contract_no, start_date, end_date, goal_text,
                        status, creator, create_time, modify_time)
values (?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)

-- name: charter.update
update lc_charter set title = ?, customer = ?, contract_no = ?, start_date = ?, end_date = ?,
                      goal_text = ?, modify_time = ?
where id = ? and project_id = ?

-- name: charter.delete
delete from lc_charter where id = ? and project_id = ?

-- name: charter.activate
update lc_charter set status = 'ACTIVE', modify_time = ? where id = ? and project_id = ? and status = 'DRAFT'

-- name: milestone.list
select id, charter_id as "charterId", name, due_date as "dueDate", status, sort, note
from lc_milestone where charter_id = ? order by sort, id

-- name: milestone.insert
insert into lc_milestone (charter_id, name, due_date, status, sort, note)
values (?, ?, ?, 'PENDING', ?, ?)

-- name: milestone.update
update lc_milestone set name = ?, due_date = ?, status = ?, sort = ?, note = ? where id = ? and charter_id = ?

-- name: milestone.delete
delete from lc_milestone where id = ? and charter_id = ?

-- name: milestone.deleteAll
delete from lc_milestone where charter_id = ?

-- ---------- LC-02 干系人登记 ----------

-- name: stakeholder.list
select id, charter_id as "charterId", name, role, org, contact, concern,
       influence, create_time as "createTime"
from lc_stakeholder where charter_id = ? order by id

-- name: stakeholder.get
select id, charter_id as "charterId", name, role, org, contact, concern, influence
from lc_stakeholder where id = ? and charter_id = ?

-- name: stakeholder.insert
insert into lc_stakeholder (charter_id, name, role, org, contact, concern, influence, create_time)
values (?, ?, ?, ?, ?, ?, ?, ?)

-- name: stakeholder.update
update lc_stakeholder set name = ?, role = ?, org = ?, contact = ?, concern = ?, influence = ?
where id = ? and charter_id = ?

-- name: stakeholder.delete
delete from lc_stakeholder where id = ? and charter_id = ?

-- name: stakeholder.deleteAll
delete from lc_stakeholder where charter_id = ?
