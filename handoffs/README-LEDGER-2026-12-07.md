# HANDOFF-LEDGER-ARCHIVE-2026-12-07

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
| 1 | [handoffs/研发阶段切片S1-AUTH-01批.md](handoffs/研发阶段切片S1-AUTH-01批.md) | 研发阶段切片S1-AUTH-01批 | 014184bc | 2026-12-07 |
| 2 | [handoffs/研发阶段切片S2-AUTH-03批.md](handoffs/研发阶段切片S2-AUTH-03批.md) | 研发阶段切片S2-AUTH-03批 | b57b0e80 | 2026-12-07 |
| 3 | [handoffs/研发阶段切片S3-CORE-01批.md](handoffs/研发阶段切片S3-CORE-01批.md) | 研发阶段切片S3-CORE-01批 | c4d3efaf | 2026-12-07 |
| 4 | [handoffs/研发阶段治理批-文档尺寸拆分与门禁适配.md](handoffs/研发阶段治理批-文档尺寸拆分与门禁适配.md) | 研发阶段治理批-文档尺寸拆分与门禁适配 | 1c687914 | 2026-12-07 |
| 5 | [handoffs/测试域Maven模块化重构方案-实施细节分册.md](handoffs/测试域Maven模块化重构方案-实施细节分册.md) | 测试域 Maven 模块化重构 · 分册（口径、冲突、验证与下一步） | ac930976 | 2026-12-07 |
| 6 | [handoffs/研发阶段切片S4-MGMT-01批.md](handoffs/研发阶段切片S4-MGMT-01批.md) | 研发阶段切片S4-MGMT-01批＋规则22补漏 | ac930976 | 2026-12-07 |
| 7 | [handoffs/研发阶段切片S5-MGMT-02批.md](handoffs/研发阶段切片S5-MGMT-02批.md) | 研发阶段切片S5-MGMT-02批 | 772d681d | 2026-12-07 |
| 8 | [handoffs/治理批-输入合成静态禁入件交付.md](handoffs/治理批-输入合成静态禁入件交付.md) | 治理批-输入合成静态禁入件交付 | a1022cf5 | 2026-12-07 |
| 9 | [handoffs/研发阶段切片S6-MGMT-03批.md](handoffs/研发阶段切片S6-MGMT-03批.md) | 研发阶段切片S6-MGMT-03批 | 52615857 | 2026-12-07 |
| 10 | [handoffs/研发阶段切片S7-MGMT-04批.md](handoffs/研发阶段切片S7-MGMT-04批.md) | 研发阶段切片S7-MGMT-04批 | e653738e | 2026-12-07 |
| 11 | [handoffs/研发阶段切片S8-REL-01批.md](handoffs/研发阶段切片S8-REL-01批.md) | 研发阶段切片S8-REL-01批 | 9e72dd3e | 2026-12-07 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
