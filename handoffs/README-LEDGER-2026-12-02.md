# HANDOFF-LEDGER-ARCHIVE-2026-12-02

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
| 1 | [handoffs/BASE-02-外部依赖申请清单.md](handoffs/BASE-02-外部依赖申请清单.md) | BASE-02 外部依赖申请清单（供甲方／DevOps 对外落实） | 34278432 | 2026-12-02 |
| 2 | [handoffs/FR-M29-访问策略与违例留痕.md](handoffs/FR-M29-访问策略与违例留痕.md) | 交接文档：FR-M29 访问策略与违例留痕落地＋FP 待挂缺口闭包 | 34278432 | 2026-12-02 |
| 3 | [handoffs/REP-24-代表页深化批.md](handoffs/REP-24-代表页深化批.md) | 交接文档：首批 24 代表页原型深化（REP-24 批次） | 6ecc8bfc | 2026-12-02 |
| 4 | [handoffs/REP-97-非代表页深化批.md](handoffs/REP-97-非代表页深化批.md) | 交接文档：非代表页 FR 验收锚定深化（REP-97 批次） | ab9fa4d8 | 2026-12-02 |
| 5 | [handoffs/BASE-04-证据流水线部分交付.md](handoffs/BASE-04-证据流水线部分交付.md) | 交接文档：BASE-04 可复探证据流水线（不依赖外部实例部分） | a2e1032f | 2026-12-02 |
| 6 | [handoffs/Q-收敛呈批-决策包.md](handoffs/Q-收敛呈批-决策包.md) | 交接文档：Q-07／Q-10／Q-13／Q-14 收敛呈批决策包 | e55ffe50 | 2026-12-02 |
| 7 | [handoffs/BASE-04-PowerShell平行入口.md](handoffs/BASE-04-PowerShell平行入口.md) | 交接文档：BASE-04 PowerShell 平行入口（含零漂移／证据摘要共享化） | 3319c40c | 2026-12-02 |
| 8 | [handoffs/check-env-PS平行入口与BOM校验.md](handoffs/check-env-PS平行入口与BOM校验.md) | 交接文档：check-env PowerShell 平行入口＋.ps1 BOM 校验防线 | 41ddc4df | 2026-12-02 |
| 9 | [handoffs/CI-原型job零漂移对齐.md](handoffs/CI-原型job零漂移对齐.md) | 交接文档：ci.yml 原型 job 补零漂移步骤（对齐本地双入口） | e0e090ed | 2026-12-02 |
| 10 | [handoffs/原型补首页布局-m01-22-home.md](handoffs/原型补首页布局-m01-22-home.md) | 交接文档 · 原型补首页布局（m01-22-home） | 4453eb79 | 2026-12-02 |
| 11 | [handoffs/Q-收敛呈批-执行预检.md](handoffs/Q-收敛呈批-执行预检.md) | Q-07／Q-10／Q-13／Q-14 收敛呈批 · 执行预检（锚点核实） | 8d83dcaf | 2026-12-02 |
| 12 | [handoffs/原型计数注释对齐与孤儿EXTRA清理.md](handoffs/原型计数注释对齐与孤儿EXTRA清理.md) | 交接文档 · 原型计数注释对齐＋孤儿 EXTRA 清理 | f4eb96c4 | 2026-12-02 |
| 13 | [handoffs/FR锚点完整性校验器-anchor-check.md](handoffs/FR锚点完整性校验器-anchor-check.md) | 交接文档：FR 锚点完整性校验器（anchor_check.py）接入证据流水线 | 07e7ea69 | 2026-12-02 |
| 14 | [handoffs/FP映射登记与规格包线校验.md](handoffs/FP映射登记与规格包线校验.md) | 交接文档：FP 映射登记校验＋规格包线回收（validate.py 入门禁） | b903af3e | 2026-12-02 |
| 15 | [handoffs/文档交叉引用校验-xref.md](handoffs/文档交叉引用校验-xref.md) | 交接文档：三件套交叉引用校验（delivery_gate xref） | 87544916 | 2026-12-02 |
| 16 | [handoffs/登记表行完整性与Q状态词表校验.md](handoffs/登记表行完整性与Q状态词表校验.md) | 交接文档：登记表行完整性＋Q 状态词表校验（docs gate 增补） | 9b146aa5 | 2026-12-02 |
| 17 | [handoffs/门禁序列变更文档时效性收尾.md](handoffs/门禁序列变更文档时效性收尾.md) | 交接文档：门禁序列变更后的文档时效性收尾（五份历史交接校订） | 4d8002d8 | 2026-12-02 |
| 18 | [handoffs/源码反硬编码审计修复-source.md](handoffs/源码反硬编码审计修复-source.md) | 源码反硬编码审计修复（第六批） | 09e30e2c | 2026-12-02 |
| 19 | [handoffs/源码反硬编码门禁化-anti-hardcode.md](handoffs/源码反硬编码门禁化-anti-hardcode.md) | 源码反硬编码门禁化（第七批） | 557ce79f | 2026-12-02 |
| 20 | [handoffs/前端健康检查测试锁-env口径与相对路径.md](handoffs/前端健康检查测试锁-env口径与相对路径.md) | 前端健康检查测试锁（第八批） | 9f63854f | 2026-12-02 |
| 21 | [handoffs/preview代理链路修复-serve-preview口径一致.md](handoffs/preview代理链路修复-serve-preview口径一致.md) | vite preview 代理链路修复（第九批） | 39e42e84 | 2026-12-02 |
| 22 | [handoffs/交接文档章节编号机检-handoff-numbering.md](handoffs/交接文档章节编号机检-handoff-numbering.md) | 交接文档章节编号机检（第十批） | af87a799 | 2026-12-02 |
| 23 | [handoffs/原型设计审计-design-audit.md](handoffs/原型设计审计-design-audit.md) | 交接文档：原型设计审计（design-audit）——全量 122 物理页＋契约机检门禁化 | 97534ad1 | 2026-12-02 |
| 24 | [handoffs/工作台布局自定义-FR-M30.md](handoffs/工作台布局自定义-FR-M30.md) | 工作台布局自定义（FR-M30 / CORE-07）交接文档 | 9f06fc34 | 2026-12-02 |
| 25 | [handoffs/门户首页重设计-分层入口.md](handoffs/门户首页重设计-分层入口.md) | 门户首页重设计——分层入口替代平铺按钮堆积 | bcd633ae | 2026-12-02 |
| 26 | [handoffs/项目交接-2026-12-02.md](handoffs/项目交接-2026-12-02.md) | 项目交接 · hermitix-pmp（2026-12-02 21:40） | d0179e0a | 2026-12-02 |
| 27 | [handoffs/Q-收敛执行-Q7-Q10-Q13-Q14.md](handoffs/Q-收敛执行-Q7-Q10-Q13-Q14.md) | 交接文档：Q-07／Q-10／Q-13／Q-14 收敛执行（用户逐条裁决后全按甲案） | 9f536b68 | 2026-12-02 |
| 28 | [handoffs/门户角色卡去留-决策分析.md](handoffs/门户角色卡去留-决策分析.md) | 决策分析：门户首页「六角色卡」去留（用户 2026-12-02 待裁项） | 95687d10 | 2026-12-02 |
| 29 | [handoffs/门户角色卡删除执行-甲案.md](handoffs/门户角色卡删除执行-甲案.md) | 执行交接：门户角色卡删除（甲案） | 789b9b28 | 2026-12-02 |
| 30 | [handoffs/测试域按测试类型聚族修复.md](handoffs/测试域按测试类型聚族修复.md) | 执行交接：测试域按测试类型聚族修复（用户 2026-12-02 反馈直修） | efcf14b2 | 2026-12-02 |

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
