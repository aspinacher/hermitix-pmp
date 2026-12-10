# HANDOFF-LEDGER-ARCHIVE-2026-12-05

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
| 1 | [handoffs/项目交接-2026-12-04.md](handoffs/项目交接-2026-12-04.md) | 项目交接 2026-12-04（全量快照，供接手人直接接管） | 330c3e38 | 2026-12-05 |
| 2 | [handoffs/解法v1.12非功能需求响应与门户平级模型登记批.md](handoffs/解法v1.12非功能需求响应与门户平级模型登记批.md) | 解法 v1.12 非功能需求响应与门户平级模型登记批 | 4aa9463f | 2026-12-05 |
| 3 | [handoffs/管理端设计文档对齐门户平级模型批.md](handoffs/管理端设计文档对齐门户平级模型批.md) | 原型设计口径刷新批——管理端设计对齐门户平级能力模块模型 | a86102b9 | 2026-12-05 |
| 4 | [handoffs/门户能力模块二次收敛批.md](handoffs/门户能力模块二次收敛批.md) | 门户能力模块二次收敛批——运维值班移除、执行调度降级与模块四字/五字化 | 44332416 | 2026-12-05 |
| 5 | [handoffs/原型口径清扫与本地部署脚本化批.md](handoffs/原型口径清扫与本地部署脚本化批.md) | 原型口径清扫与本地部署脚本化批 | 52463c67 | 2026-12-05 |
| 6 | [handoffs/精准测试页深化批.md](handoffs/精准测试页深化批.md) | 精准测试页深化批——m10-11 双 tab＋交互规格到可实现粒度 | 345b0d76 | 2026-12-05 |
| 7 | [handoffs/空间导航阶段化批.md](handoffs/空间导航阶段化批.md) | 空间导航阶段化批——从「菜单堆叠」到「按阶段聚焦」 | e7b60e7d | 2026-12-05 |
| 8 | [handoffs/门户模块第三次收敛与命名整改批.md](handoffs/门户模块第三次收敛与命名整改批.md) | 门户模块第三次收敛与命名整改批——调研与问卷移出、行业术语正名 | ace7bbf7 | 2026-12-05 |
| 9 | [handoffs/双壳收敛与页面完备度基线批.md](handoffs/双壳收敛与页面完备度基线批.md) | 双壳收敛与页面完备度基線批——业务页全量挂空间壳＋渐进披露＋质量门禁 | 00393d0b | 2026-12-05 |
| 10 | [handoffs/文档体系方法论重构方案.md](handoffs/文档体系方法论重构方案.md) | 文档体系方法论重构方案（需求／方案／原型三分治理） | 1abd22e5 | 2026-12-05 |
| 11 | [handoffs/文档分段审核批.md](handoffs/文档分段审核批.md) | 文档分段审核报告——对照 GB/T 8567-2006／GB/T 9385-2008／DDD | e6e154ab | 2026-12-05 |
| 12 | [handoffs/M7完整版-EXTRA文案去重批.md](handoffs/M7完整版-EXTRA文案去重批.md) | M7 完整版——EXTRA 文案与需求验收点重复清零批 | 8e50ac4e | 2026-12-05 |
| 13 | [handoffs/跨文档语义重复清零与persona默认阶段落地批.md](handoffs/跨文档语义重复清零与persona默认阶段落地批.md) | 跨文档语义重复清零＋persona 默认阶段落地批 | 777ae3c3 | 2026-12-05 |
| 14 | [handoffs/文档目录命名合规批.md](handoffs/文档目录命名合规批.md) | 文档目录命名合规批（AGENTS 横切硬规则 #10） | b4885a58 | 2026-12-05 |
| 15 | [handoffs/指定测试机验证与后端部署冒烟批.md](handoffs/指定测试机验证与后端部署冒烟批.md) | 指定测试机验证与后端部署冒烟批（AGENTS #11 落地） | 035f364e | 2026-12-05 |
| 16 | [handoffs/部署测试双入口固化批.md](handoffs/部署测试双入口固化批.md) | 部署测试双入口固化批（#11 可复探化） | 9a279939 | 2026-12-05 |
| 17 | [handoffs/双入口全量对齐实测批.md](handoffs/双入口全量对齐实测批.md) | 双入口全量对齐实测批（verify-all 真跑） | f4a7a42e | 2026-12-05 |
| 18 | [handoffs/服务类双入口实测批.md](handoffs/服务类双入口实测批.md) | 服务类双入口实测批（serve-prototype／run-backend） | 3428c526 | 2026-12-05 |
| 19 | [handoffs/部署镜像保留策略批.md](handoffs/部署镜像保留策略批.md) | 部署镜像保留策略批（--prune） | 20c69ac5 | 2026-12-05 |
| 20 | [handoffs/原型语义级复审批.md](handoffs/原型语义级复审批.md) | 原型语义级复审批（A-A-A／mock 标注） | a5e7969c | 2026-12-05 |
| 21 | [handoffs/BASE-02环境落地方案.md](handoffs/BASE-02环境落地方案.md) | BASE-02 环境落地方案（Q-12 T0 评审输入，稿件） | ded667f1 | 2026-12-05 |
| 22 | [handoffs/部署镜像加固批.md](handoffs/部署镜像加固批.md) | 部署镜像加固批（非 root／HEALTHCHECK／JVM 容器参数） | 014fdec6 | 2026-12-05 |
| 23 | [handoffs/外部阻塞呈报-测试机网络不可达.md](handoffs/外部阻塞呈报-测试机网络不可达.md) | 外部阻塞呈报：指定测试机网络不可达（2026-12-05 起） | c4ddaf4b | 2026-12-05 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
