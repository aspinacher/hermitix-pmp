---
name: project-定位
description: hermitix-load 是 Go 压测引擎，脚本参考 LoadRunner 但执行模型为自有的三段流水线设计
metadata:
  type: project
---

hermitix-load 是自主可控的压测引擎，**语言为 Go（2026-11-08 从 Java 切换）**。

与 LoadRunner 的关系（用户明确要求，设计取舍的判据）：

| 维度 | 对齐方式 |
|---|---|
| 脚本编写 | 高度对齐：`Init`/`Action`/`End` 三段、事务、集合点、参数化、关联、思考时间、检查点 |
| 架构 | 部分对齐：Controller / Agent 分离；sink 机制与 Agent 主动出站是自有设计 |
| 执行模型 | 自有：**报文组装与发送线程池解耦的三段流水线**，打破"一个用户=一个线程" |
| 参数化 | 自有增强：本地 `.dat` + 测试数据管理引擎（TDM）双通道，取值策略在 TDM 侧管理 |

三个核心决策：三段流水线（compose/net/process 耗时独立上报）、流控与资源解耦
（open/fixed/closed）、数据回流多 Sink（执行机不感知部署模式）。

**Why:** 用户要求脚本平移成本低 + 相同资源下 TPS 稳定可预期 + 瓶颈可归因到具体阶段。

**How to apply:**
- 任何脚本 API 设计先问"LoadRunner 对应什么、语义是否一致"；`Init`/`End` 每用户一次、
  `Action` 才受迭代控制，这三条不可妥协
- 新增执行模型设计时，不要回退到"一个 goroutine 跑完一段"——会同时失去容量控制与 composeMs 可观测性
- 完整设计在 `docs/01-06`，进度在 `docs/06-实施计划.md`

相关：[[project-构建环境]]
