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

- 归档分册：　handoffs/README-LEDGER-2026-12-01.md、handoffs/README-LEDGER-2026-12-02.md、handoffs/README-LEDGER-2026-12-03.md、handoffs/README-LEDGER-2026-12-04.md、handoffs/README-LEDGER-2026-12-05.md
- 全量台账合计：136 份（本索引近 60 批＋归档分册）
- 校验口径：`--check` 合并主索引＋全部分册覆盖 handoffs/ 全部 .md
| 77 | [handoffs/解法v1.12非功能需求响应与门户平级模型登记批.md](handoffs/解法v1.12非功能需求响应与门户平级模型登记批.md) | 解法 v1.12 非功能需求响应与门户平级模型登记批 | 4aa9463 | 2026-12-05 |
| 78 | [handoffs/管理端设计文档对齐门户平级模型批.md](handoffs/管理端设计文档对齐门户平级模型批.md) | 原型设计口径刷新批——管理端设计对齐门户平级能力模块模型 | a86102b | 2026-12-05 |
| 79 | [handoffs/门户能力模块二次收敛批.md](handoffs/门户能力模块二次收敛批.md) | 门户能力模块二次收敛批——运维值班移除、执行调度降级与模块四字/五字化 | 4433241 | 2026-12-05 |
| 80 | [handoffs/原型口径清扫与本地部署脚本化批.md](handoffs/原型口径清扫与本地部署脚本化批.md) | 原型口径清扫与本地部署脚本化批 | 52463c6 | 2026-12-05 |
| 81 | [handoffs/精准测试页深化批.md](handoffs/精准测试页深化批.md) | 精准测试页深化批——m10-11 双 tab＋交互规格到可实现粒度 | 345b0d7 | 2026-12-05 |
| 82 | [handoffs/空间导航阶段化批.md](handoffs/空间导航阶段化批.md) | 空间导航阶段化批——从「菜单堆叠」到「按阶段聚焦」 | e7b60e7 | 2026-12-05 |
| 83 | [handoffs/门户模块第三次收敛与命名整改批.md](handoffs/门户模块第三次收敛与命名整改批.md) | 门户模块第三次收敛与命名整改批——调研与问卷移出、行业术语正名 | ace7bbf | 2026-12-05 |
| 84 | [handoffs/双壳收敛与页面完备度基线批.md](handoffs/双壳收敛与页面完备度基线批.md) | 双壳收敛与页面完备度基線批——业务页全量挂空间壳＋渐进披露＋质量门禁 | 00393d0 | 2026-12-05 |
| 85 | [handoffs/文档体系方法论重构方案.md](handoffs/文档体系方法论重构方案.md) | 文档体系方法论重构方案（需求／方案／原型三分治理） | 1abd22e | 2026-12-05 |
| 86 | [handoffs/文档分段审核批.md](handoffs/文档分段审核批.md) | 文档分段审核报告——对照 GB/T 8567-2006／GB/T 9385-2008／DDD | e6e154a | 2026-12-05 |
| 87 | [handoffs/M7完整版-EXTRA文案去重批.md](handoffs/M7完整版-EXTRA文案去重批.md) | M7 完整版——EXTRA 文案与需求验收点重复清零批 | 8e50ac4 | 2026-12-05 |
| 88 | [handoffs/跨文档语义重复清零与persona默认阶段落地批.md](handoffs/跨文档语义重复清零与persona默认阶段落地批.md) | 跨文档语义重复清零＋persona 默认阶段落地批 | 777ae3c | 2026-12-05 |
| 89 | [handoffs/文档目录命名合规批.md](handoffs/文档目录命名合规批.md) | 文档目录命名合规批（AGENTS 横切硬规则 #10） | b4885a5 | 2026-12-05 |
| 90 | [handoffs/指定测试机验证与后端部署冒烟批.md](handoffs/指定测试机验证与后端部署冒烟批.md) | 指定测试机验证与后端部署冒烟批（AGENTS #11 落地） | 035f364 | 2026-12-05 |
| 91 | [handoffs/部署测试双入口固化批.md](handoffs/部署测试双入口固化批.md) | 部署测试双入口固化批（#11 可复探化） | 9a27993 | 2026-12-05 |
| 92 | [handoffs/双入口全量对齐实测批.md](handoffs/双入口全量对齐实测批.md) | 双入口全量对齐实测批（verify-all 真跑） | f4a7a42 | 2026-12-05 |
| 93 | [handoffs/服务类双入口实测批.md](handoffs/服务类双入口实测批.md) | 服务类双入口实测批（serve-prototype／run-backend） | 3428c52 | 2026-12-05 |
| 94 | [handoffs/部署镜像保留策略批.md](handoffs/部署镜像保留策略批.md) | 部署镜像保留策略批（--prune） | 20c69ac | 2026-12-05 |
| 95 | [handoffs/原型语义级复审批.md](handoffs/原型语义级复审批.md) | 原型语义级复审批（A-A-A／mock 标注） | a5e7969 | 2026-12-05 |
| 96 | [handoffs/BASE-02环境落地方案.md](handoffs/BASE-02环境落地方案.md) | BASE-02 环境落地方案（Q-12 T0 评审输入，稿件） | ded667f | 2026-12-05 |
| 97 | [handoffs/部署镜像加固批.md](handoffs/部署镜像加固批.md) | 部署镜像加固批（非 root／HEALTHCHECK／JVM 容器参数） | 014fdec | 2026-12-05 |
| 98 | [handoffs/外部阻塞呈报-测试机网络不可达.md](handoffs/外部阻塞呈报-测试机网络不可达.md) | 外部阻塞呈报：指定测试机网络不可达（2026-12-05 起） | c4ddaf4 | 2026-12-05 |
| 99 | [handoffs/CI门禁对齐批.md](handoffs/CI门禁对齐批.md) | CI 门禁对齐批（第三入口与本地双入口同构） | c702f6b | 2026-12-06 |
| 100 | [handoffs/FR-M30前端实现契约对审报告.md](handoffs/FR-M30前端实现契约对审报告.md) | FR-M30 前端实现 vs 原型契约对审报告 | 594ff10 | 2026-12-06 |
| 101 | [handoffs/端到端链闭环复查批.md](handoffs/端到端链闭环复查批.md) | 端到端链闭环复查批（需求 §9.2 六链 vs 原型锚点） | 53e3582 | 2026-12-06 |
| 102 | [handoffs/解法需求响应完备性对审批.md](handoffs/解法需求响应完备性对审批.md) | 解法→需求响应完备性对审批 | 189ed15 | 2026-12-06 |
| 103 | [handoffs/实施计划任务覆盖对审批.md](handoffs/实施计划任务覆盖对审批.md) | 实施计划→解法/需求 任务覆盖对审批 | 2d275f1 | 2026-12-06 |
| 104 | [handoffs/项目一页纸总览.md](handoffs/项目一页纸总览.md) | hermitix-pmp 项目一页纸总览（交付视角） | a65e8f5 | 2026-12-06 |
| 105 | [handoffs/挂起项终审.md](handoffs/挂起项终审.md) | 挂起项终审（承诺 vs 现状核对） | 7099383 | 2026-12-06 |
| 106 | [handoffs/仓库卫生终检批.md](handoffs/仓库卫生终检批.md) | 仓库卫生终检批 | d6819b0 | 2026-12-06 |
| 107 | [handoffs/YAML深度解析门禁建立批.md](handoffs/YAML深度解析门禁建立批.md) | YAML 深度解析门禁建立批（yaml_audit） | dbbbe82 | 2026-12-06 |
| 108 | [handoffs/门禁自审批.md](handoffs/门禁自审批.md) | 门禁自审批（断言清单 vs 实际捕获） | 2a931c6 | 2026-12-06 |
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

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
