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

-- ---------- LC-03 需求登记/评审/RTM ----------

-- name: requirement.list
select id, code, title, priority, status, charter_milestone_id as "charterMilestoneId",
       creator, create_time as "createTime", modify_time as "modifyTime",
       (select count(1) from lc_requirement_link k where k.requirement_id = r.id and k.target_type = 'CASE') as "caseCount",
       (select count(1) from lc_requirement_link k where k.requirement_id = r.id and k.target_type = 'DEFECT') as "defectCount",
       (select count(1) from lc_requirement_review v where v.requirement_id = r.id) as "reviewCount"
from lc_requirement r where r.project_id = ? order by r.id desc

-- name: requirement.get
select id, project_id as "projectId", code, title, description, priority, status,
       charter_milestone_id as "charterMilestoneId", creator,
       create_time as "createTime", modify_time as "modifyTime"
from lc_requirement where id = ? and project_id = ?

-- name: requirement.insert
insert into lc_requirement (project_id, code, title, description, priority, status,
                            charter_milestone_id, creator, create_time, modify_time)
values (?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?)

-- name: requirement.update
update lc_requirement set title = ?, description = ?, priority = ?, status = ?,
                          charter_milestone_id = ?, modify_time = ?
where id = ? and project_id = ?

-- name: requirement.delete
delete from lc_requirement where id = ? and project_id = ?

-- name: requirement.nextCode
select count(1) + 1 as "next" from lc_requirement where project_id = ?

-- name: requirement.link.deleteAll
delete from lc_requirement_link where requirement_id = ?

-- name: review.list
select id, requirement_id as "requirementId", conclusion, participants, review_date as "reviewDate",
       note, create_time as "createTime"
from lc_requirement_review where requirement_id = ? order by id

-- name: review.insert
insert into lc_requirement_review (requirement_id, conclusion, participants, review_date, note, create_time)
values (?, ?, ?, ?, ?, ?)

-- name: review.markReviewed
update lc_requirement set status = 'REVIEWED', modify_time = ?
where id = ? and status = 'DRAFT'

-- name: link.list
select id, requirement_id as "requirementId", target_type as "targetType", target_id as "targetId"
from lc_requirement_link where requirement_id = ? order by target_type, target_id

-- name: link.insert
insert into lc_requirement_link (requirement_id, target_type, target_id, create_time)
values (?, ?, ?, ?)

-- name: link.delete
delete from lc_requirement_link where id = ? and requirement_id = ?

-- name: rtm.matrix
select r.id, r.code, r.title, r.priority, r.status,
       (select count(1) from lc_requirement_link k where k.requirement_id = r.id and k.target_type = 'CASE') as "caseCount",
       (select count(1) from lc_requirement_link k where k.requirement_id = r.id and k.target_type = 'DEFECT') as "defectCount",
       (select count(1) from lc_requirement_link k where k.requirement_id = r.id and k.target_type = 'MILESTONE') as "milestoneCount",
       (select count(1) from lc_requirement_review v where v.requirement_id = r.id) as "reviewCount"
from lc_requirement r where r.project_id = ? order by r.code

-- ---------- LC-04 设计评审与基线 ----------

-- name: lcReview.list
select id, project_id as "projectId", target_type as "targetType", target_ref as "targetRef",
       conclusion, participants, review_date as "reviewDate", creator, create_time as "createTime",
       (select count(1) from lc_review_opinion o where o.review_id = w.id) as "opinionCount"
from lc_review w where w.project_id = ? order by w.id desc

-- name: lcReview.get
select id, project_id as "projectId", target_type as "targetType", target_ref as "targetRef",
       conclusion, participants, review_date as "reviewDate", creator, create_time as "createTime"
from lc_review where id = ? and project_id = ?

-- name: lcReview.insert
insert into lc_review (project_id, target_type, target_ref, conclusion, participants, review_date, creator, create_time)
values (?, ?, ?, ?, ?, ?, ?, ?)

-- name: lcReview.opinion.insert
insert into lc_review_opinion (review_id, opinion_text, sort) values (?, ?, ?)

-- name: lcReview.opinion.list
select id, review_id as "reviewId", opinion_text as "opinionText", sort
from lc_review_opinion where review_id = ? order by sort, id

-- name: lcReview.opinion.deleteAll
delete from lc_review_opinion where review_id = ?

-- name: lcReview.delete
delete from lc_review where id = ? and project_id = ?

-- name: baseline.list
select id, project_id as "projectId", target_type as "targetType", target_ref as "targetRef",
       baseline_tag as "baselineTag", snapshot_ref as "snapshotRef", set_by as "setBy", set_at as "setAt"
from lc_baseline where project_id = ? and target_type = ? and target_ref = ?
order by set_at desc, id desc

-- name: baseline.exists
select id from lc_baseline where project_id = ? and target_type = ? and target_ref = ? and baseline_tag = ?
-- name: baseline.insert
insert into lc_baseline (project_id, target_type, target_ref, baseline_tag, snapshot_ref, set_by, set_at)
values (?, ?, ?, ?, ?, ?, ?)
