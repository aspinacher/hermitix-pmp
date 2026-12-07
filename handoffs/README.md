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


## 3. 归档指针（AGENTS 硬规则 22 拆分：近 60 批在主索引，更早按提交年归档）

- 归档分册：　handoffs/README-LEDGER-2026-12-01.md、handoffs/README-LEDGER-2026-12-02.md、handoffs/README-LEDGER-2026-12-03.md、handoffs/README-LEDGER-2026-12-04.md、handoffs/README-LEDGER-2026-12-05.md、handoffs/README-LEDGER-2026-12-06.md
- 全量台账合计：168 份（本索引近 60 批＋归档分册）
- 校验口径：`--check` 合并主索引＋全部分册覆盖 handoffs/ 全部 .md
| 109 | [handoffs/矩阵版本一致性门禁批.md](handoffs/矩阵版本一致性门禁批.md) | 矩阵版本一致性门禁批（漂移修复＋机检固化） | a8fc11e | 2026-12-06 |
| 110 | [handoffs/解法变更记录可追性对表批.md](handoffs/解法变更记录可追性对表批.md) | 解法变更记录可追性对表批（五层对审收尾） | 2c065e4 | 2026-12-06 |
| 111 | [handoffs/变更记录可追性门禁批.md](handoffs/变更记录可追性门禁批.md) | 变更记录可追性门禁批（changelog_audit） | f00cdc2 | 2026-12-06 |
| 112 | [handoffs/交接索引月度对账批.md](handoffs/交接索引月度对账批.md) | 交接索引月度对账批（内部收尾） | 0b6301d | 2026-12-06 |
| 113 | [handoffs/测试机恢复后收口批.md](handoffs/测试机恢复后收口批.md) | 测试机恢复后收口批（三项挂起实测全清） | 767278b | 2026-12-06 |
| 114 | [handoffs/原型部署测试机批.md](handoffs/原型部署测试机批.md) | 原型部署测试机批（122 页静态站点） | 1bff430 | 2026-12-06 |
| 115 | [handoffs/研发阶段切片S1-AUTH-01批.md](handoffs/研发阶段切片S1-AUTH-01批.md) | 研发阶段切片S1-AUTH-01批 | 014184b | 2026-12-07 |
| 116 | [handoffs/研发阶段切片S2-AUTH-03批.md](handoffs/研发阶段切片S2-AUTH-03批.md) | 研发阶段切片S2-AUTH-03批 | b57b0e8 | 2026-12-07 |
| 117 | [handoffs/研发阶段切片S3-CORE-01批.md](handoffs/研发阶段切片S3-CORE-01批.md) | 研发阶段切片S3-CORE-01批 | c4d3efa | 2026-12-07 |
| 118 | [handoffs/研发阶段治理批-文档尺寸拆分与门禁适配.md](handoffs/研发阶段治理批-文档尺寸拆分与门禁适配.md) | 研发阶段治理批-文档尺寸拆分与门禁适配 | 1c68791 | 2026-12-07 |
| 119 | [handoffs/测试域Maven模块化重构方案-实施细节分册.md](handoffs/测试域Maven模块化重构方案-实施细节分册.md) | 测试域 Maven 模块化重构 · 分册（口径、冲突、验证与下一步） | ac93097 | 2026-12-07 |
| 120 | [handoffs/研发阶段切片S4-MGMT-01批.md](handoffs/研发阶段切片S4-MGMT-01批.md) | 研发阶段切片S4-MGMT-01批＋规则22补漏 | ac93097 | 2026-12-07 |
| 121 | [handoffs/研发阶段切片S5-MGMT-02批.md](handoffs/研发阶段切片S5-MGMT-02批.md) | 研发阶段切片S5-MGMT-02批 | 772d681 | 2026-12-07 |
| 122 | [handoffs/治理批-输入合成静态禁入件交付.md](handoffs/治理批-输入合成静态禁入件交付.md) | 治理批-输入合成静态禁入件交付 | a1022cf | 2026-12-07 |
| 123 | [handoffs/研发阶段切片S6-MGMT-03批.md](handoffs/研发阶段切片S6-MGMT-03批.md) | 研发阶段切片S6-MGMT-03批 | 5261585 | 2026-12-07 |
| 124 | [handoffs/研发阶段切片S7-MGMT-04批.md](handoffs/研发阶段切片S7-MGMT-04批.md) | 研发阶段切片S7-MGMT-04批 | e653738 | 2026-12-07 |
| 125 | [handoffs/研发阶段切片S8-REL-01批.md](handoffs/研发阶段切片S8-REL-01批.md) | 研发阶段切片S8-REL-01批 | 9e72dd3 | 2026-12-07 |
| 126 | [handoffs/研发阶段切片S9-QA-01批.md](handoffs/研发阶段切片S9-QA-01批.md) | 研发阶段切片S9-QA-01批 | 1831cd6 | 2026-12-08 |
| 127 | [handoffs/研发阶段切片S10-QA-02批.md](handoffs/研发阶段切片S10-QA-02批.md) | 研发阶段切片S10-QA-02批 | f9c6be3 | 2026-12-08 |
| 128 | [handoffs/治理批-Q1P1持久化基础设施切片.md](handoffs/治理批-Q1P1持久化基础设施切片.md) | 治理批-Q1P1持久化基础设施切片 | 0a4a88c | 2026-12-08 |
| 129 | [handoffs/治理批-Q1P2-org域迁移.md](handoffs/治理批-Q1P2-org域迁移.md) | 治理批-Q1P2-org域迁移 | 165ef3e | 2026-12-08 |
| 130 | [handoffs/治理批-Q1P3-testing域迁移.md](handoffs/治理批-Q1P3-testing域迁移.md) | 治理批-Q1P3-testing域迁移 | db9c61a | 2026-12-08 |
| 131 | [handoffs/治理批-Q1P4-mgmt-release域迁移.md](handoffs/治理批-Q1P4-mgmt-release域迁移.md) | 治理批-Q1P4-mgmt+release域迁移 | 3303141 | 2026-12-08 |
| 132 | [handoffs/治理批-Q1P5-auth域迁移.md](handoffs/治理批-Q1P5-auth域迁移.md) | 治理批-Q1P5-auth域迁移（Q1收官） | 1393f66 | 2026-12-08 |
| 133 | [handoffs/治理批-Q1P6-跨控制器互通验证.md](handoffs/治理批-Q1P6-跨控制器互通验证.md) | 治理批-Q1P6-跨控制器互通验证（Q1收官） | 45f0ff4 | 2026-12-08 |
| 134 | [handoffs/研发阶段切片S11-QA-03批.md](handoffs/研发阶段切片S11-QA-03批.md) | 研发阶段切片S11-QA-03批 | 956e6c9 | 2026-12-08 |
| 135 | [handoffs/治理批-⑪告警线三度触发与治理.md](handoffs/治理批-⑪告警线三度触发与治理.md) | 治理批-⑪告警线三度触发与治理 | 3dce3bc | 2026-12-08 |
| 136 | [handoffs/研发阶段切片S12-QA-04批.md](handoffs/研发阶段切片S12-QA-04批.md) | 研发阶段切片S12-QA-04批 | 3dce3bc | 2026-12-08 |
| 137 | [handoffs/研发阶段切片S13-QA-05批.md](handoffs/研发阶段切片S13-QA-05批.md) | 研发阶段切片S13-QA-05批 | ed28b6b | 2026-12-08 |
| 138 | [handoffs/研发阶段切片S14-QA-06批.md](handoffs/研发阶段切片S14-QA-06批.md) | 研发阶段切片S14-QA-06批 | 049580d | 2026-12-08 |
| 139 | [handoffs/研发阶段切片S15-MGMT-05批.md](handoffs/研发阶段切片S15-MGMT-05批.md) | 研发阶段切片S15-MGMT-05批 | e7688cb | 2026-12-08 |
| 140 | [handoffs/研发阶段切片S16-QA-07批.md](handoffs/研发阶段切片S16-QA-07批.md) | 研发阶段切片S16-QA-07批 | 5aca407 | 2026-12-08 |
| 141 | [handoffs/研发阶段切片S17-QA-08批.md](handoffs/研发阶段切片S17-QA-08批.md) | 研发阶段切片S17-QA-08批 | a9d1210 | 2026-12-08 |
| 142 | [handoffs/研发阶段切片S18-QA-09批.md](handoffs/研发阶段切片S18-QA-09批.md) | 研发阶段切片S18-QA-09批 | c98fa50 | 2026-12-08 |
| 143 | [handoffs/研发阶段切片S19-QA-10批.md](handoffs/研发阶段切片S19-QA-10批.md) | 研发阶段切片S19-QA-10批 | 77e6589 | 2026-12-08 |
| 144 | [handoffs/研发阶段切片S20-QA-11批.md](handoffs/研发阶段切片S20-QA-11批.md) | 研发阶段切片S20-QA-11批 | b122ea9 | 2026-12-08 |
| 145 | [handoffs/研发阶段切片S21-QA-12批.md](handoffs/研发阶段切片S21-QA-12批.md) | 研发阶段切片S21-QA-12批 | a215591 | 2026-12-08 |
| 146 | [handoffs/研发阶段切片S22-QA-13批.md](handoffs/研发阶段切片S22-QA-13批.md) | 研发阶段切片S22-QA-13批 | 796b0d8 | 2026-12-08 |
| 147 | [handoffs/研发阶段切片S23-QA-14批.md](handoffs/研发阶段切片S23-QA-14批.md) | 研发阶段切片S23-QA-14批 | c56badd | 2026-12-08 |
| 148 | [handoffs/研发阶段切片S25-QA-15批.md](handoffs/研发阶段切片S25-QA-15批.md) | 研发阶段切片S25-QA-15批 | 42cc497 | 2026-12-08 |
| 149 | [handoffs/研发阶段切片S27-QA-16批.md](handoffs/研发阶段切片S27-QA-16批.md) | 研发阶段切片S27-QA-16批 | cc32377 | 2026-12-08 |
| 150 | [handoffs/研发阶段切片S29-QA-17批.md](handoffs/研发阶段切片S29-QA-17批.md) | 研发阶段切片S29-QA-17批 | e887414 | 2026-12-08 |
| 151 | [handoffs/研发阶段切片S31-QA-18批.md](handoffs/研发阶段切片S31-QA-18批.md) | 研发阶段切片S31-QA-18批 | 6c476d0 | 2026-12-08 |
| 152 | [handoffs/研发阶段切片S33-QA-19批.md](handoffs/研发阶段切片S33-QA-19批.md) | 研发阶段切片S33-QA-19批 | 1eee396 | 2026-12-08 |
| 153 | [handoffs/研发阶段切片S35-QA-20批.md](handoffs/研发阶段切片S35-QA-20批.md) | 研发阶段切片S35-QA-20批 | 57ed518 | 2026-12-08 |
| 154 | [handoffs/研发阶段切片S37-QA-21批.md](handoffs/研发阶段切片S37-QA-21批.md) | 研发阶段切片S37-QA-21批 | dd88e6c | 2026-12-08 |
| 155 | [handoffs/研发阶段切片S39-QA-22批.md](handoffs/研发阶段切片S39-QA-22批.md) | 研发阶段切片S39-QA-22批 | ccca70e | 2026-12-08 |
| 156 | [handoffs/研发阶段切片S41-QA-23批.md](handoffs/研发阶段切片S41-QA-23批.md) | 研发阶段切片S41-QA-23批 | e5a5c39 | 2026-12-08 |
| 157 | [handoffs/研发阶段切片S43-QA-24批.md](handoffs/研发阶段切片S43-QA-24批.md) | 研发阶段切片S43-QA-24批 | 9aed724 | 2026-12-08 |
| 158 | [handoffs/研发阶段切片S45-QA-25批.md](handoffs/研发阶段切片S45-QA-25批.md) | 研发阶段切片S45-QA-25批 | f2898cb | 2026-12-08 |
| 159 | [handoffs/研发阶段切片S47-QA-26批.md](handoffs/研发阶段切片S47-QA-26批.md) | 研发阶段切片S47-QA-26批 | 5070120 | 2026-12-08 |
| 160 | [handoffs/研发阶段切片S49-QA-27批.md](handoffs/研发阶段切片S49-QA-27批.md) | 研发阶段切片S49-QA-27批 | a7c994b | 2026-12-08 |
| 161 | [handoffs/研发阶段切片S51-QA-28批.md](handoffs/研发阶段切片S51-QA-28批.md) | 研发阶段切片S51-QA-28批 | f395889 | 2026-12-08 |
| 162 | [handoffs/治理批-研发阶段收口评估.md](handoffs/治理批-研发阶段收口评估.md) | 治理批-研发阶段收口评估 | 51fac9d | 2026-12-08 |
| 163 | [handoffs/治理批-稳定性复验与口径抽查.md](handoffs/治理批-稳定性复验与口径抽查.md) | 治理批-稳定性复验与口径抽查 | acd8935 | 2026-12-08 |
| 164 | [handoffs/治理批-技术债盘点与attachMinutes接线.md](handoffs/治理批-技术债盘点与attachMinutes接线.md) | 治理批-技术债盘点与attachMinutes接线 | 99718a2 | 2026-12-08 |
| 165 | [handoffs/治理批-打磨第三轮-no-op盘点与测试补齐.md](handoffs/治理批-打磨第三轮-no-op盘点与测试补齐.md) | 治理批-打磨第三轮-no-op盘点与attachMinutes测试补齐 | ab0ff50 | 2026-12-08 |
| 166 | [handoffs/治理批-MemberRolePort角色授权映射接线.md](handoffs/治理批-MemberRolePort角色授权映射接线.md) | 治理批-MemberRolePort角色授权映射接线 | 1a57583 | 2026-12-08 |
| 167 | [handoffs/治理批-M02M01联动端到端验证.md](handoffs/治理批-M02M01联动端到端验证.md) | 治理批-M02M01联动端到端验证 | bdf15f8 | 2026-12-08 |
| 168 | [handoffs/治理批-会议纪要反查查询面.md](handoffs/治理批-会议纪要反查查询面.md) | 治理批-会议纪要反查查询面 | f58f700 | 2026-12-08 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
