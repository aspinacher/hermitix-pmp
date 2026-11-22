-- lifecycle 域 SQL（LC-09 验收单流程）——key 前缀 acceptance. / acceptItem.，避让既有键
-- 口径：验收单列表带项合计/通过子查询（头部汇总条）；验收项更新带 and acceptance_id 归属守卫；
-- 结论流转的 ❌ 拦截用 acceptItem.countFail（有 FAIL 项时 PASSED/CONDITIONAL 一律拒绝）。

-- name: acceptance.list
select a.id, a.project_id as "projectId", a.title, a.basis_ref as "basisRef",
       a.accept_date as "acceptDate", a.customer_signer as "customerSigner",
       a.customer_sign_at as "customerSignAt", a.conclusion, a.creator,
       a.create_time as "createTime",
       (select count(1) from lc_acceptance_item i where i.acceptance_id = a.id) as "itemTotal",
       (select count(1) from lc_acceptance_item i where i.acceptance_id = a.id and i.result = 'PASS') as "itemPassed"
from lc_acceptance a
where a.project_id = ?
order by a.id desc

-- name: acceptance.get
select id, project_id as "projectId", title, basis_ref as "basisRef",
       accept_date as "acceptDate", customer_signer as "customerSigner",
       customer_sign_at as "customerSignAt", conclusion, creator, create_time as "createTime"
from lc_acceptance where id = ? and project_id = ?

-- name: acceptance.insert
insert into lc_acceptance (project_id, title, basis_ref, accept_date, customer_signer, customer_sign_at, conclusion, creator, create_time)
values (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)

-- name: acceptance.update
update lc_acceptance set conclusion = ?, customer_signer = ?, customer_sign_at = ?
where id = ? and project_id = ?

-- ---------- LC-09 验收项清单 ----------

-- name: acceptItem.list
select id, acceptance_id as "acceptanceId", deliverable, result, note, defect_ref as "defectRef"
from lc_acceptance_item
where acceptance_id = ?
order by id

-- name: acceptItem.get
select id, acceptance_id as "acceptanceId", deliverable, result, note, defect_ref as "defectRef"
from lc_acceptance_item where id = ?

-- name: acceptItem.insert
insert into lc_acceptance_item (acceptance_id, deliverable, result, note, defect_ref)
values (?, ?, ?, ?, ?)

-- name: acceptItem.update
update lc_acceptance_item set result = ?, note = ?, defect_ref = ?
where id = ? and acceptance_id = ?

-- name: acceptItem.deleteAll
delete from lc_acceptance_item where acceptance_id = ?

-- name: acceptItem.countFail
select count(1) as "fail" from lc_acceptance_item where acceptance_id = ? and result = 'FAIL'
