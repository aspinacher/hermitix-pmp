# HANDOFF-LEDGER-ARCHIVE-2026-12-08

| DOC-VERSION | v1.0（2026-12-07 SPLIT） | DOC-STATUS | REVIEW | MOTHER | handoffs/README.md |

> SPLIT-POINTER-LINE

| # | HANDOFF-DOC | TITLE-H1 | STATUS-COMMIT | DATE |
|---|---|---|---|---|
# 交接文档索引（handoffs/ 台账）

> 本文件由 `python tools/doclint/handoff_index.py` 自动生成，勿手改；刷新＝重跑该命令（cwd 无关，与 handoff_numbering.py 同款结构锚定）。新鲜度校验＝`python tools/doclint/handoff_index.py --check`（已挂 `scripts/verify-all.sh`／`.ps1` 的 docs gate）。索引只做跨篇检索与提交对账，不替代单篇内容；单篇内部结构由 `handoff_numbering.py` 机检。

## 1. 用途与刷新纪律

- 用途：按批次首次入库序给全部交接文档一本总账——文件名、主题（文档 H1）、首次提交短哈希与日期四列，支持「哪个批次写了什么、落在哪个提交」双向检索。
- 刷新时机：每批新交接文档 `git add` 并提交后重跑一次（`python tools/doclint/handoff_index.py`）；同批多篇同时入库时表内相邻，序次按 git 报告顺序。
- 与门禁分工：`handoff_numbering.py` 管单篇 `## N.` 1..N 连续（本索引自身同样受检）；本索引管跨篇台账，其**新鲜度由本工具 `--check` 机检**（docs gate 第五步）——行集与 handoffs/ 文件集不一致、或已入库行仍标「未提交」，即 FAIL，处置＝重跑生成器（自愈路径唯一且明确）。
- 表内「未提交」行＝文件已落盘但未入库，提交后重跑即转正。

## 2. 批次总表（按首次提交入库序）

| 序号 | 交接文档 | 主题（文档 H1） | 首次提交 | 日期 |
|---|---|---|---|---|
| 1 | [handoffs/研发阶段切片S9-QA-01批.md](handoffs/研发阶段切片S9-QA-01批.md) | 研发阶段切片S9-QA-01批 | 1831cd68 | 2026-12-08 |
| 2 | [handoffs/研发阶段切片S10-QA-02批.md](handoffs/研发阶段切片S10-QA-02批.md) | 研发阶段切片S10-QA-02批 | f9c6be3e | 2026-12-08 |
| 3 | [handoffs/治理批-Q1P1持久化基础设施切片.md](handoffs/治理批-Q1P1持久化基础设施切片.md) | 治理批-Q1P1持久化基础设施切片 | 0a4a88c0 | 2026-12-08 |
| 4 | [handoffs/治理批-Q1P2-org域迁移.md](handoffs/治理批-Q1P2-org域迁移.md) | 治理批-Q1P2-org域迁移 | 165ef3e7 | 2026-12-08 |
| 5 | [handoffs/治理批-Q1P3-testing域迁移.md](handoffs/治理批-Q1P3-testing域迁移.md) | 治理批-Q1P3-testing域迁移 | db9c61a3 | 2026-12-08 |
| 6 | [handoffs/治理批-Q1P4-mgmt-release域迁移.md](handoffs/治理批-Q1P4-mgmt-release域迁移.md) | 治理批-Q1P4-mgmt+release域迁移 | 3303141b | 2026-12-08 |
| 7 | [handoffs/治理批-Q1P5-auth域迁移.md](handoffs/治理批-Q1P5-auth域迁移.md) | 治理批-Q1P5-auth域迁移（Q1收官） | 1393f66e | 2026-12-08 |
| 8 | [handoffs/治理批-Q1P6-跨控制器互通验证.md](handoffs/治理批-Q1P6-跨控制器互通验证.md) | 治理批-Q1P6-跨控制器互通验证（Q1收官） | 45f0ff4f | 2026-12-08 |
| 9 | [handoffs/研发阶段切片S11-QA-03批.md](handoffs/研发阶段切片S11-QA-03批.md) | 研发阶段切片S11-QA-03批 | 956e6c97 | 2026-12-08 |
| 10 | [handoffs/治理批-⑪告警线三度触发与治理.md](handoffs/治理批-⑪告警线三度触发与治理.md) | 治理批-⑪告警线三度触发与治理 | 3dce3bc5 | 2026-12-08 |
| 11 | [handoffs/研发阶段切片S12-QA-04批.md](handoffs/研发阶段切片S12-QA-04批.md) | 研发阶段切片S12-QA-04批 | 3dce3bc5 | 2026-12-08 |
| 12 | [handoffs/研发阶段切片S13-QA-05批.md](handoffs/研发阶段切片S13-QA-05批.md) | 研发阶段切片S13-QA-05批 | ed28b6b5 | 2026-12-08 |
| 13 | [handoffs/研发阶段切片S14-QA-06批.md](handoffs/研发阶段切片S14-QA-06批.md) | 研发阶段切片S14-QA-06批 | 049580d2 | 2026-12-08 |
| 14 | [handoffs/研发阶段切片S15-MGMT-05批.md](handoffs/研发阶段切片S15-MGMT-05批.md) | 研发阶段切片S15-MGMT-05批 | e7688cb5 | 2026-12-08 |
| 15 | [handoffs/研发阶段切片S16-QA-07批.md](handoffs/研发阶段切片S16-QA-07批.md) | 研发阶段切片S16-QA-07批 | 5aca407a | 2026-12-08 |
| 16 | [handoffs/研发阶段切片S17-QA-08批.md](handoffs/研发阶段切片S17-QA-08批.md) | 研发阶段切片S17-QA-08批 | a9d12107 | 2026-12-08 |
| 17 | [handoffs/研发阶段切片S18-QA-09批.md](handoffs/研发阶段切片S18-QA-09批.md) | 研发阶段切片S18-QA-09批 | c98fa509 | 2026-12-08 |
| 18 | [handoffs/研发阶段切片S19-QA-10批.md](handoffs/研发阶段切片S19-QA-10批.md) | 研发阶段切片S19-QA-10批 | 77e65896 | 2026-12-08 |
| 19 | [handoffs/研发阶段切片S20-QA-11批.md](handoffs/研发阶段切片S20-QA-11批.md) | 研发阶段切片S20-QA-11批 | b122ea91 | 2026-12-08 |
| 20 | [handoffs/研发阶段切片S21-QA-12批.md](handoffs/研发阶段切片S21-QA-12批.md) | 研发阶段切片S21-QA-12批 | a215591d | 2026-12-08 |
| 21 | [handoffs/研发阶段切片S22-QA-13批.md](handoffs/研发阶段切片S22-QA-13批.md) | 研发阶段切片S22-QA-13批 | 796b0d89 | 2026-12-08 |
| 22 | [handoffs/研发阶段切片S23-QA-14批.md](handoffs/研发阶段切片S23-QA-14批.md) | 研发阶段切片S23-QA-14批 | c56badd0 | 2026-12-08 |
| 23 | [handoffs/研发阶段切片S25-QA-15批.md](handoffs/研发阶段切片S25-QA-15批.md) | 研发阶段切片S25-QA-15批 | 42cc497f | 2026-12-08 |
| 24 | [handoffs/研发阶段切片S27-QA-16批.md](handoffs/研发阶段切片S27-QA-16批.md) | 研发阶段切片S27-QA-16批 | cc323770 | 2026-12-08 |
| 25 | [handoffs/研发阶段切片S29-QA-17批.md](handoffs/研发阶段切片S29-QA-17批.md) | 研发阶段切片S29-QA-17批 | e8874148 | 2026-12-08 |
| 26 | [handoffs/研发阶段切片S31-QA-18批.md](handoffs/研发阶段切片S31-QA-18批.md) | 研发阶段切片S31-QA-18批 | 6c476d07 | 2026-12-08 |
| 27 | [handoffs/研发阶段切片S33-QA-19批.md](handoffs/研发阶段切片S33-QA-19批.md) | 研发阶段切片S33-QA-19批 | 1eee396a | 2026-12-08 |
| 28 | [handoffs/研发阶段切片S35-QA-20批.md](handoffs/研发阶段切片S35-QA-20批.md) | 研发阶段切片S35-QA-20批 | 57ed518f | 2026-12-08 |
| 29 | [handoffs/研发阶段切片S37-QA-21批.md](handoffs/研发阶段切片S37-QA-21批.md) | 研发阶段切片S37-QA-21批 | dd88e6c4 | 2026-12-08 |
| 30 | [handoffs/研发阶段切片S39-QA-22批.md](handoffs/研发阶段切片S39-QA-22批.md) | 研发阶段切片S39-QA-22批 | ccca70e0 | 2026-12-08 |
| 31 | [handoffs/研发阶段切片S41-QA-23批.md](handoffs/研发阶段切片S41-QA-23批.md) | 研发阶段切片S41-QA-23批 | e5a5c396 | 2026-12-08 |
| 32 | [handoffs/研发阶段切片S43-QA-24批.md](handoffs/研发阶段切片S43-QA-24批.md) | 研发阶段切片S43-QA-24批 | 9aed724d | 2026-12-08 |
| 33 | [handoffs/研发阶段切片S45-QA-25批.md](handoffs/研发阶段切片S45-QA-25批.md) | 研发阶段切片S45-QA-25批 | f2898cb2 | 2026-12-08 |
| 34 | [handoffs/研发阶段切片S47-QA-26批.md](handoffs/研发阶段切片S47-QA-26批.md) | 研发阶段切片S47-QA-26批 | 50701200 | 2026-12-08 |
| 35 | [handoffs/研发阶段切片S49-QA-27批.md](handoffs/研发阶段切片S49-QA-27批.md) | 研发阶段切片S49-QA-27批 | a7c994bf | 2026-12-08 |
| 36 | [handoffs/研发阶段切片S51-QA-28批.md](handoffs/研发阶段切片S51-QA-28批.md) | 研发阶段切片S51-QA-28批 | f395889b | 2026-12-08 |
| 37 | [handoffs/治理批-研发阶段收口评估.md](handoffs/治理批-研发阶段收口评估.md) | 治理批-研发阶段收口评估 | 51fac9dc | 2026-12-08 |
| 38 | [handoffs/治理批-稳定性复验与口径抽查.md](handoffs/治理批-稳定性复验与口径抽查.md) | 治理批-稳定性复验与口径抽查 | acd89356 | 2026-12-08 |
| 39 | [handoffs/治理批-技术债盘点与attachMinutes接线.md](handoffs/治理批-技术债盘点与attachMinutes接线.md) | 治理批-技术债盘点与attachMinutes接线 | 99718a2c | 2026-12-08 |
| 40 | [handoffs/治理批-打磨第三轮-no-op盘点与测试补齐.md](handoffs/治理批-打磨第三轮-no-op盘点与测试补齐.md) | 治理批-打磨第三轮-no-op盘点与attachMinutes测试补齐 | ab0ff500 | 2026-12-08 |
| 41 | [handoffs/治理批-MemberRolePort角色授权映射接线.md](handoffs/治理批-MemberRolePort角色授权映射接线.md) | 治理批-MemberRolePort角色授权映射接线 | 1a57583f | 2026-12-08 |
| 42 | [handoffs/治理批-M02M01联动端到端验证.md](handoffs/治理批-M02M01联动端到端验证.md) | 治理批-M02M01联动端到端验证 | bdf15f87 | 2026-12-08 |
| 43 | [handoffs/治理批-会议纪要反查查询面.md](handoffs/治理批-会议纪要反查查询面.md) | 治理批-会议纪要反查查询面 | f58f7001 | 2026-12-08 |
| 44 | [handoffs/治理批-看板数据导出.md](handoffs/治理批-看板数据导出.md) | 治理批-看板数据导出 | 6c3b6e6f | 2026-12-08 |
| 45 | [handoffs/治理批-外部缺陷同步接收面.md](handoffs/治理批-外部缺陷同步接收面.md) | 治理批-外部缺陷同步接收面 | 0c69cbe6 | 2026-12-08 |
| 46 | [handoffs/治理批-便签域补齐.md](handoffs/治理批-便签域补齐.md) | 治理批-便签域补齐 | 6900c6c7 | 2026-12-08 |
| 47 | [handoffs/治理批-工作汇报域.md](handoffs/治理批-工作汇报域.md) | 治理批-工作汇报域 | d7b173a4 | 2026-12-08 |
| 48 | [handoffs/治理批-协作域集成冒烟.md](handoffs/治理批-协作域集成冒烟.md) | 治理批-协作域集成冒烟 | 22828ab0 | 2026-12-08 |
| 49 | [handoffs/治理批-授权链路四步串链.md](handoffs/治理批-授权链路四步串链.md) | 治理批-授权链路四步串链 | 8bd6f9ac | 2026-12-08 |
| 50 | [handoffs/治理批-工作汇报API测试补齐.md](handoffs/治理批-工作汇报API测试补齐.md) | 治理批-工作汇报API测试补齐 | 380debf6 | 2026-12-08 |
| 51 | [handoffs/治理批-便签API测试补齐.md](handoffs/治理批-便签API测试补齐.md) | 治理批-便签API测试补齐 | 92210e28 | 2026-12-08 |
| 52 | [handoffs/治理批-外部缺陷同步API端点.md](handoffs/治理批-外部缺陷同步API端点.md) | 治理批-外部缺陷同步API端点 | 7e6fdcb8 | 2026-12-08 |
| 53 | [handoffs/治理批-外部缺陷同步签名升级HMAC.md](handoffs/治理批-外部缺陷同步签名升级HMAC.md) | 治理批-外部缺陷同步签名升级HMAC | b18682de | 2026-12-08 |
| 54 | [handoffs/治理批-外部缺陷同步数据面.md](handoffs/治理批-外部缺陷同步数据面.md) | 治理批-外部缺陷同步数据面 | 9dbb9438 | 2026-12-08 |
| 55 | [handoffs/治理批-协作域API集成冒烟.md](handoffs/治理批-协作域API集成冒烟.md) | 治理批-协作域API集成冒烟 | 054858ae | 2026-12-08 |
| 56 | [handoffs/治理批-跨三域集成冒烟.md](handoffs/治理批-跨三域集成冒烟.md) | 治理批-跨三域集成冒烟 | 3190340c | 2026-12-08 |
| 57 | [handoffs/治理批-拒绝消息口径统一.md](handoffs/治理批-拒绝消息口径统一.md) | 治理批-拒绝消息口径统一 | a0ad0c76 | 2026-12-08 |
| 58 | [handoffs/治理批-风险计数端口接线.md](handoffs/治理批-风险计数端口接线.md) | 治理批-风险计数端口接线 | 19c01b64 | 2026-12-08 |
| 59 | [handoffs/治理批-发布状态端口接线.md](handoffs/治理批-发布状态端口接线.md) | 治理批-发布状态端口接线 | b3abf5e7 | 2026-12-08 |
| 60 | [handoffs/治理批-审批计数端口接线.md](handoffs/治理批-审批计数端口接线.md) | 治理批-审批计数端口接线 | b864d983 | 2026-12-08 |
| 61 | [handoffs/治理批-审批计数端到端.md](handoffs/治理批-审批计数端到端.md) | 治理批-审批计数端到端 | e39e3d73 | 2026-12-08 |
| 62 | [handoffs/治理批-JPA回读断言.md](handoffs/治理批-JPA回读断言.md) | 治理批-JPA回读断言 | 5996c444 | 2026-12-08 |
| 63 | [handoffs/治理批-协作域JPA持久化投影.md](handoffs/治理批-协作域JPA持久化投影.md) | 治理批-协作域JPA持久化投影 | 355c3514 | 2026-12-08 |
| 64 | [handoffs/治理批-开放集成域JPA持久化投影.md](handoffs/治理批-开放集成域JPA持久化投影.md) | 治理批-开放集成域JPA持久化投影 | aec4c0ac | 2026-12-08 |
| 65 | [handoffs/治理批-风险域JPA持久化投影.md](handoffs/治理批-风险域JPA持久化投影.md) | 治理批-风险域JPA持久化投影 | 5264e012 | 2026-12-08 |
| 66 | [handoffs/治理批-知识域JPA持久化投影.md](handoffs/治理批-知识域JPA持久化投影.md) | 治理批-知识域JPA持久化投影 | e5dcaaa6 | 2026-12-08 |
| 67 | [handoffs/治理批-投递域JPA持久化投影.md](handoffs/治理批-投递域JPA持久化投影.md) | 治理批-投递域JPA持久化投影 | b89af148 | 2026-12-08 |
| 68 | [handoffs/治理批-审计域JPA持久化投影.md](handoffs/治理批-审计域JPA持久化投影.md) | 治理批-审计域JPA持久化投影 | de81e81f | 2026-12-08 |
| 69 | [handoffs/治理批-运维域JPA持久化投影.md](handoffs/治理批-运维域JPA持久化投影.md) | 治理批-运维域JPA持久化投影 | 6c5db6f4 | 2026-12-08 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
