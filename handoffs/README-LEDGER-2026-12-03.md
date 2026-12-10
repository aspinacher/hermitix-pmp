# HANDOFF-LEDGER-ARCHIVE-2026-12-03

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
| 1 | [handoffs/空间导航测试块按测试类型合并.md](handoffs/空间导航测试块按测试类型合并.md) | 执行交接：空间导航测试块按测试类型合并（用户 2026-12-03 00:00 指令直修） | 0a1e00f3 | 2026-12-03 |
| 2 | [handoffs/Q-收敛呈批-决策包-第二批.md](handoffs/Q-收敛呈批-决策包-第二批.md) | Q 收敛呈批·决策包（第二批：Q-09 / Q-11 / Q-12 / Q-15） | 2d16d920 | 2026-12-03 |
| 3 | [handoffs/Q-收敛执行-第二批.md](handoffs/Q-收敛执行-第二批.md) | 执行交接：Q 收敛第二批（Q-09 / Q-11 / Q-12 / Q-15，用户「继续」按四甲执行） | 2564ec3d | 2026-12-03 |
| 4 | [handoffs/dgate修复与纳入docs门禁.md](handoffs/dgate修复与纳入docs门禁.md) | 执行交接：dgate 存量 FAIL 修复与纳入 docs 门禁 | 19b2309c | 2026-12-03 |
| 5 | [handoffs/面包屑口径统一与m10-10动作序修复.md](handoffs/面包屑口径统一与m10-10动作序修复.md) | 执行交接：面包屑口径统一＋m10-10 动作序修复（历史遗留三项之二） | a8878337 | 2026-12-03 |
| 6 | [handoffs/P0-P3视觉优先级逐页标注-甲案执行.md](handoffs/P0-P3视觉优先级逐页标注-甲案执行.md) | 执行交接：P0–P3 视觉优先级逐页标注（甲案执行） | 86813592 | 2026-12-03 |
| 7 | [handoffs/P级-交付任务对照-对账呈批.md](handoffs/P级-交付任务对照-对账呈批.md) | P 级 × 交付任务对照——对账呈批 | c91090fa | 2026-12-03 |
| 8 | [handoffs/F1闭环-QA-01扩范围承接FR-M24.md](handoffs/F1闭环-QA-01扩范围承接FR-M24.md) | F1 闭环——QA-01 扩范围承接 FR-M24（甲案执行） | 9835b2c0 | 2026-12-03 |
| 9 | [handoffs/FR-M24分期口径三文档对齐.md](handoffs/FR-M24分期口径三文档对齐.md) | FR-M24 分期口径三文档对齐（F1 甲案收尾） | f10e8158 | 2026-12-03 |
| 10 | [handoffs/平台管理回流落地页裁诀.md](handoffs/平台管理回流落地页裁诀.md) | 「平台管理」回流落地页裁诀（设计审计批待复查项闭环） | 2a1dd979 | 2026-12-03 |
| 11 | [handoffs/文档头状态行时效性清扫.md](handoffs/文档头状态行时效性清扫.md) | 文档头状态行时效性清扫（需求 v1.7／解法 v1.8／README） | 6f83cd23 | 2026-12-03 |
| 12 | [handoffs/外部输入催办清单-v1.md](handoffs/外部输入催办清单-v1.md) | 外部输入催办清单 v1（供甲方／DevOps 按节点落实） | 807becc2 | 2026-12-03 |
| 13 | [handoffs/外部输入催办清单-编制批.md](handoffs/外部输入催办清单-编制批.md) | 外部输入催办清单-编制批 | 807becc2 | 2026-12-03 |
| 14 | [handoffs/README验证章节与门禁现状对读.md](handoffs/README验证章节与门禁现状对读.md) | README验证章节与门禁现状对读 | cd995352 | 2026-12-03 |
| 15 | [handoffs/交接文档索引-生成器与台账.md](handoffs/交接文档索引-生成器与台账.md) | 交接文档索引-生成器与台账 | 8b1ea470 | 2026-12-03 |
| 16 | [handoffs/外部输入催办消息模板-v1.md](handoffs/外部输入催办消息模板-v1.md) | 外部输入催办消息模板 v1（按清单状态裁剪后发出） | 3fe90dcf | 2026-12-03 |
| 17 | [handoffs/外部输入催办消息模板-编制批.md](handoffs/外部输入催办消息模板-编制批.md) | 外部输入催办消息模板-编制批 | 3fe90dcf | 2026-12-03 |
| 18 | [handoffs/交接索引新鲜度校验挂门禁.md](handoffs/交接索引新鲜度校验挂门禁.md) | 交接索引新鲜度校验挂门禁 | c83a5bc3 | 2026-12-03 |
| 19 | [handoffs/全仓口径清扫-序号旧叙事Q对读.md](handoffs/全仓口径清扫-序号旧叙事Q对读.md) | 全仓口径清扫-序号自称/旧叙事/Q五处对读 | a2bfa887 | 2026-12-03 |
| 20 | [handoffs/环境清单登记台账-v1.md](handoffs/环境清单登记台账-v1.md) | 环境清单登记台账 v1（唯一环境事实落点） | 58dd6b19 | 2026-12-03 |
| 21 | [handoffs/环境清单登记台账-补建批.md](handoffs/环境清单登记台账-补建批.md) | 环境清单登记台账-补建批 | 58dd6b19 | 2026-12-03 |
| 22 | [handoffs/NFR可用性目标归属与未验登记.md](handoffs/NFR可用性目标归属与未验登记.md) | NFR可用性目标归属与未验登记 | c7447168 | 2026-12-03 |
| 23 | [handoffs/handoffs层引用机检纳入D1.md](handoffs/handoffs层引用机检纳入D1.md) | 执行交接：handoffs 层引用机检纳入 dgate D1 | c442d016 | 2026-12-03 |
| 24 | [handoffs/三件套状态对读与核销链归位.md](handoffs/三件套状态对读与核销链归位.md) | 执行交接：外部输入三件套状态对读与核销链归位 | 6b9358e0 | 2026-12-03 |
| 25 | [handoffs/消息模板与催办清单措辞对读.md](handoffs/消息模板与催办清单措辞对读.md) | 执行交接：消息模板与催办清单措辞一致性对读 | f446625a | 2026-12-03 |
| 26 | [handoffs/解法与实施变更记录版本链补建.md](handoffs/解法与实施变更记录版本链补建.md) | 执行交接：解法与实施计划变更记录／版本链对读与补建 | 05f4901d | 2026-12-03 |
| 27 | [handoffs/README全面对读与CI第三入口补挂.md](handoffs/README全面对读与CI第三入口补挂.md) | 执行交接：README 全面对读、解法完整性复查与 CI 第三入口补挂 | 49ad99ed | 2026-12-03 |
| 28 | [handoffs/BASE任务状态与批次交付对读.md](handoffs/BASE任务状态与批次交付对读.md) | 执行交接：BASE 任务状态字段与批次档案实际交付对读 | 39ff4fdb | 2026-12-03 |
| 29 | [handoffs/BASE-02全文通读-外部依赖对读.md](handoffs/BASE-02全文通读-外部依赖对读.md) | BASE-02 全文通读与外部依赖三件套对读 | d5e66e03 | 2026-12-03 |
| 30 | [handoffs/消息模板与催办清单BASE-02措辞对读.md](handoffs/消息模板与催办清单BASE-02措辞对读.md) | 消息模板与催办清单 BASE-02 措辞对读（§5 改后同步批） | ed6411dc | 2026-12-03 |
| 31 | [handoffs/工程模块通读与dgate-D1扩层.md](handoffs/工程模块通读与dgate-D1扩层.md) | 工程模块文档通读与 dgate D1 扩层（product/design-docs＋归档入口） | f3d524d5 | 2026-12-03 |
| 32 | [handoffs/工程模块技术基线核查-零drift.md](handoffs/工程模块技术基线核查-零drift.md) | 工程模块与技术基线核查（零 drift 留痕） | c001d62c | 2026-12-03 |
| 33 | [handoffs/原型P级分层权威抽查-全可机检.md](handoffs/原型P级分层权威抽查-全可机检.md) | 原型 P 级分层权威抽查与 §4.1 全可机检化 | b1994357 | 2026-12-03 |
| 34 | [handoffs/测试域Maven模块化重构方案.md](handoffs/测试域Maven模块化重构方案.md) | 测试域 Maven 模块化重构方案（按测试类型独立 jar，不拆服务） | d9ed25b0 | 2026-12-03 |
| 35 | [handoffs/项目交接-2026-12-03.md](handoffs/项目交接-2026-12-03.md) | 项目交接 2026-12-03（全量快照，供接手人直接接管） | 5419f012 | 2026-12-03 |
| 36 | [handoffs/章程起草撤销与全局章程取证批.md](handoffs/章程起草撤销与全局章程取证批.md) | 章程起草撤销与全局章程取证批 | 31bc1757 | 2026-12-03 |
| 37 | [handoffs/pri规则门禁挂载批.md](handoffs/pri规则门禁挂载批.md) | pri 规则门禁挂载批（§4.1 机械化规则并入原型门禁） | 1025db2f | 2026-12-03 |
| 38 | [handoffs/测试类型升格为域卡-原型呈现层.md](handoffs/测试类型升格为域卡-原型呈现层.md) | 执行交接：测试域按测试类型升格为域卡（原型呈现层，用户裁诀后直修） | a82c6e34 | 2026-12-03 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
