---
name: hermitix-orbit-node-identity-bridge
description: 运维中心的两套节点表（executor_node 执行机身份 / ops_node 部署目标）id 不同空间，靠节点名搭桥；改节点模型别丢这条桥
metadata: 
  node_type: memory
  type: project
  originSessionId: 934849cc-9f94-43ba-a1ae-bcff3c372d83
  modified: 2026-10-26T09:19:03.752Z
---

**运维中心有**两套**节点表，id 不同空间**——查「部署/执行为什么没动静」先看这里：

- `executor_node`（executor 插件，`/api/v1/nodes`）：**执行机身份**——agent 启动调
  `/api/v1/nodes/register` 按名认领预建节点，拿到它的 id，用于心跳（`/nodes/{id}/heartbeat`）、
  压测认领（`/executions/claim`）、运维认领（`/ops/agent/claim`）。
- `ops_node`（ops 插件，`/api/v1/ops/nodes`）：**部署目标**——命令编排 / 挡板部署选它，`kind` LOCAL/REMOTE。

**Why（2026-10-17 运维中心重构的暗坑，S-95）**：旧模型 `ops_host.kind=NODE` **绑定** `executor_node`
（其 `node_id` 就是执行机 id），agent 认领用的是同一个 id → 对得上；重构把 `ops_host` 换成**独立自增**的
`ops_node`、不再引用 `executor_node`，而 agent 仍用执行机 id 认领 → `node.beat` 与 `step.nodeId` 都落空
→ **REMOTE 步骤永不被领取**（挡板容器/虚机部署、任何 ops REMOTE 部署都卡在这）。

**How to apply**：
- 现在由**节点名**搭桥：`ops_node` 名有唯一键，同一台机器两处同名；agent 认领请求带 `nodeName`，
  `OpsAgentHandler.resolveNodeId` 按「name 命中优先、nodeId 兼容」解析出 ops id。
- **回传契约（S-31）**：agent 回传 `/api/v1/ops/agent/result` 用 **`runId` + `seq`**（**不是** `taskId`——
  claim 载荷本就没 `taskId`，用它会 `runId=0` → `1004`，步骤永远停 `RUNNING`）。go / rust 分支若认 `taskId` 要同批对齐。
- **修法是桥、不是模型统一**：两表仍并存。根治（合一或显式互链）是平台级重构，别擅自改模型。
- **一般化教训**：重构换表时，**跨表/跨插件的"标识桥"（谁是同一实体）最容易丢**——旧表靠外键/绑定表达，
  新表若换成各自自增 id，链就断在运行期、编译期看不出来。换表前先问「原来靠什么把两处对上」。
- **验过的真机链**（2026-10-26，`lab_up` 起容器 agent）：注册→按名认领→REMOTE 步骤执行→`runId+seq` 回传→运行收敛；
  挡板下发在真机解包 `scripts/httpServer/`。仍缺：`java -jar disguiser.jar` 在 `:11000` 起服务（需伪装器制品）。

关联：[[hermitix-orbit-plugin-system]]、[[hermitix-orbit-data-stack]]、[[hermitix-orbit-mock-disguiser]]。
