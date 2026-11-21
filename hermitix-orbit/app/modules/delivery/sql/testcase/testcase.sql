-- 用例（testcase）插件 SQL 目录：代码按 key 引用（`ctx.sql("testcase.*")`），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头/结尾）与基础语句拼接使用，**边缘空格是语义的一部分**。

-- ===== 新建用例（CaseCreate）=====
-- name: testcase.caseCreate.insert
insert into test_case (project_id, work_type, name, description, module, tags, case_type, version, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 0)

-- ===== 删除用例（CaseDelete，软删除）=====
-- name: testcase.caseDelete.softDelete
update test_case set is_deleted = 1, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- ===== 用例详情（CaseDetail）=====
-- name: testcase.caseDetail.byId
select id, name, description, module, tags, case_type as "caseType", version, creator, create_time as "createTime", update_time as "updateTime" from test_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- ===== 用例列表（CaseList，动态 WHERE + 分页）=====
-- name: testcase.caseList.where.base
where is_deleted = 0 and project_id = ? and work_type = ?
-- name: testcase.caseList.where.keyword
 and (name like ? or description like ?)
-- name: testcase.caseList.list
select id, name, description, module, tags, case_type as "caseType", version, creator, create_time as "createTime", update_time as "updateTime" from test_case 
-- name: testcase.caseList.list.order
 order by id desc
-- name: testcase.caseList.count
select count(*) from test_case 

-- ===== 更新用例（CaseUpdate）=====
-- name: testcase.caseUpdate.exists
select id from test_case where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: testcase.caseUpdate.update
update test_case set name = ?, description = ?, module = ?, tags = ?, case_type = ?, version = version + 1, update_time = ? where id = ?
-- name: testcase.caseUpdate.versionById
select version from test_case where id = ?

-- ===== 首页数据看板 =====

-- name: testcase.dashboard.count
select '功能用例' as label, count(*) as `value` from test_case where is_deleted = 0

-- ===== 项目看板（S-143 P3）：`?` 是当前项目 id =====

-- name: testcase.projectDashboard.casesByType
select coalesce(case_type, '未分类') as label, count(*) as `value`
from test_case where project_id = ? and is_deleted = 0
group by case_type order by `value` desc
