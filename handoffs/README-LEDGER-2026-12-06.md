# HANDOFF-LEDGER-ARCHIVE-2026-12-06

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
| 1 | [handoffs/CI门禁对齐批.md](handoffs/CI门禁对齐批.md) | CI 门禁对齐批（第三入口与本地双入口同构） | c702f6b5 | 2026-12-06 |
| 2 | [handoffs/FR-M30前端实现契约对审报告.md](handoffs/FR-M30前端实现契约对审报告.md) | FR-M30 前端实现 vs 原型契约对审报告 | 594ff107 | 2026-12-06 |
| 3 | [handoffs/端到端链闭环复查批.md](handoffs/端到端链闭环复查批.md) | 端到端链闭环复查批（需求 §9.2 六链 vs 原型锚点） | 53e3582a | 2026-12-06 |
| 4 | [handoffs/解法需求响应完备性对审批.md](handoffs/解法需求响应完备性对审批.md) | 解法→需求响应完备性对审批 | 189ed158 | 2026-12-06 |
| 5 | [handoffs/实施计划任务覆盖对审批.md](handoffs/实施计划任务覆盖对审批.md) | 实施计划→解法/需求 任务覆盖对审批 | 2d275f16 | 2026-12-06 |
| 6 | [handoffs/项目一页纸总览.md](handoffs/项目一页纸总览.md) | hermitix-pmp 项目一页纸总览（交付视角） | a65e8f5a | 2026-12-06 |
| 7 | [handoffs/挂起项终审.md](handoffs/挂起项终审.md) | 挂起项终审（承诺 vs 现状核对） | 70993832 | 2026-12-06 |
| 8 | [handoffs/仓库卫生终检批.md](handoffs/仓库卫生终检批.md) | 仓库卫生终检批 | d6819b06 | 2026-12-06 |
| 9 | [handoffs/YAML深度解析门禁建立批.md](handoffs/YAML深度解析门禁建立批.md) | YAML 深度解析门禁建立批（yaml_audit） | dbbbe827 | 2026-12-06 |
| 10 | [handoffs/门禁自审批.md](handoffs/门禁自审批.md) | 门禁自审批（断言清单 vs 实际捕获） | 2a931c69 | 2026-12-06 |
| 11 | [handoffs/矩阵版本一致性门禁批.md](handoffs/矩阵版本一致性门禁批.md) | 矩阵版本一致性门禁批（漂移修复＋机检固化） | a8fc11e1 | 2026-12-06 |
| 12 | [handoffs/解法变更记录可追性对表批.md](handoffs/解法变更记录可追性对表批.md) | 解法变更记录可追性对表批（五层对审收尾） | 2c065e42 | 2026-12-06 |
| 13 | [handoffs/变更记录可追性门禁批.md](handoffs/变更记录可追性门禁批.md) | 变更记录可追性门禁批（changelog_audit） | f00cdc25 | 2026-12-06 |
| 14 | [handoffs/交接索引月度对账批.md](handoffs/交接索引月度对账批.md) | 交接索引月度对账批（内部收尾） | 0b6301df | 2026-12-06 |
| 15 | [handoffs/测试机恢复后收口批.md](handoffs/测试机恢复后收口批.md) | 测试机恢复后收口批（三项挂起实测全清） | 767278b0 | 2026-12-06 |
| 16 | [handoffs/原型部署测试机批.md](handoffs/原型部署测试机批.md) | 原型部署测试机批（122 页静态站点） | 1bff4303 | 2026-12-06 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
