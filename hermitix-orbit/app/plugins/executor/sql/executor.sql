-- 执行机（executor）插件 SQL 目录：代码按 key 引用（`ctx.sql("executor.*")`），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头/结尾）与基础语句拼接使用，**边缘空格是语义的一部分**。

-- ===== 节点列表（NodeList）=====
-- name: executor.nodeList.list
select id, name, address, status, running_tasks as "runningTasks", concurrency, cpu_usage as "cpuUsage", memory_usage as "memoryUsage", last_heartbeat as "lastHeartbeat" from executor_node order by id

-- ===== 按名查节点（NodeCreate / NodeRegister 共用）=====
-- name: executor.node.byName
select id, name, status, concurrency from executor_node where name = ?

-- ===== 预建节点（NodeCreate）=====
-- name: executor.nodeCreate.insert
insert into executor_node (name, address, status, running_tasks, concurrency, last_heartbeat) values (?, null, 'OFFLINE', 0, ?, null)

-- ===== 心跳（NodeHeartbeat）=====
-- name: executor.nodeHeartbeat.byId
select id, status from executor_node where id = ?
-- name: executor.nodeHeartbeat.update
-- S-33（上游 P-15）：心跳**不写 running_tasks**——该列的唯一属主是 claim/finish 的增减写
-- （spec-performance.executionClaim.*）。旧版心跳用 agent 自报值覆盖，与增减写打架：
-- 「claim+1 → 心跳报 0 → finish-1」净 -1（被 case when 夹到 0）、任务在跑时心跳的 1 又会被
-- finish 吃掉——计数只增不减/口径漂移即由此来。心跳只更新「活着」的证据（CPU/内存/时间）。
update executor_node set cpu_usage = ?, memory_usage = ?, last_heartbeat = ? where id = ?
-- name: executor.nodeHeartbeat.holdings
select e.id as "executionId", e.status from perf_execution e join perf_execution_node n on n.execution_id = e.id where n.node_id = ? and e.status in ('PENDING', 'RUNNING', 'STOPPED') order by e.id

-- ===== 注册（NodeRegister）=====
-- name: executor.nodeRegister.update
update executor_node set status = 'ONLINE', address = ?, running_tasks = 0, last_heartbeat = ? where id = ?
-- name: executor.nodeRegister.updateWithConcurrency
update executor_node set status = 'ONLINE', address = ?, concurrency = ?, running_tasks = 0, last_heartbeat = ? where id = ?

-- ===== 上下线 / 维护（NodeStatuses）=====
-- name: executor.nodeStatuses.update
update executor_node set status = ? where id = ?
-- name: executor.nodeStatuses.updateOffline
-- S-305：OFFLINE 语义＝回收该节点全部持有（NodeOfflineReleaser 置 FAILED+删 holdings，不经 report 的 -1），
-- 计数必须同步归零——否则每轮离线泄漏 1 槽，攒满即「并发已满」假红/真灾（幽灵槽位）。
update executor_node set status = ?, running_tasks = 0 where id = ?
