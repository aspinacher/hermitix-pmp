# HANDOFF-LEDGER-ARCHIVE-2026-12-04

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
| 1 | [handoffs/门户平级能力模块重构.md](handoffs/门户平级能力模块重构.md) | 执行交接：门户/侧边栏/空间导航重构成平级能力模块（用户连续修正后直修） | 3d6f2d31 | 2026-12-04 |
| 2 | [handoffs/外部输入催办消息-第1次-2026-12-04.md](handoffs/外部输入催办消息-第1次-2026-12-04.md) | 外部输入催办消息·第 1 次（双周常规催办，裁剪稿） | 14ded157 | 2026-12-04 |
| 3 | [handoffs/Maven方案Phase0三项登记批.md](handoffs/Maven方案Phase0三项登记批.md) | Maven 方案 Phase 0 三项登记批（实施计划重排收尾） | 249b677b | 2026-12-04 |
| 4 | [handoffs/解法3.3包结构约定登记批.md](handoffs/解法3.3包结构约定登记批.md) | 解法 §3.3 包结构约定登记批（在册待办 4 收口） | f52f3f75 | 2026-12-04 |
| 5 | [handoffs/项目交接快照当前态口径清扫批.md](handoffs/项目交接快照当前态口径清扫批.md) | 项目交接快照当前态口径清扫批 | d3312ccd | 2026-12-04 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
