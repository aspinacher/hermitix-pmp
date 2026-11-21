-- 执行机（executor）插件 SQL 目录：代码按 key 引用（`ctx.sql("executor.*")`），源码里不含任何 SQL 字面量。
-- S-309 R2：执行机=Machine 资源（ops_resource 单表，label domain=perf）——id 即资源 id，NodeCreate/NodeRegister
-- 发放的就是它。spec/status 两列 JSON 的拆装在 handler 侧用 Jackson 完成（MachineSupport），SQL 只做整列读写：
-- H2 测试轨与 MySQL 双方言等价，不依赖任何方言 JSON 函数（H2 实证：json_extract/json_set/json_value 均不存在）。
-- 片段类语句（以空格开头/结尾）与基础语句拼接使用，**边缘空格是语义的一部分**。

-- ===== 节点列表（NodeList）=====
-- name: executor.nodeList.list
select id, name, labels, spec, status from ops_resource where kind = 'Machine' order by id

-- ===== 按名查节点（NodeCreate 幂等 / NodeRegister 认领）=====
-- name: executor.node.byName
select id, name, labels, spec, status from ops_resource where kind = 'Machine' and name = ?

-- ===== 按 id 查节点（NodeHeartbeat / NodeStatuses）=====
-- name: executor.node.byId
select id, name, labels, spec, status from ops_resource where kind = 'Machine' and id = ?

-- ===== 预建节点（NodeCreate：labels/spec/status 由 handler 组 JSON 文本传入）=====
-- name: executor.nodeCreate.insert
insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time)
values ('Machine', ?, 'default', ?, ?, ?, 1, ?, ?, ?, ?)

-- ===== 节点整列写回（NodeRegister / NodeHeartbeat / NodeStatuses：handler 读改写后整体落回）=====
-- name: executor.node.update
update ops_resource set spec = ?, status = ?, modify_time = ? where kind = 'Machine' and id = ?

-- ===== 心跳的持有查询（NodeHeartbeat：停止指令通道，性能域表）=====
-- name: executor.nodeHeartbeat.holdings
select e.id as "executionId", e.status from perf_execution e join perf_execution_node n on n.execution_id = e.id where n.node_id = ? and e.status in ('PENDING', 'RUNNING', 'STOPPED') order by e.id
