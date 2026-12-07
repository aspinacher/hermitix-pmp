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
| 1 | [handoffs/BASE-03-工程骨架.md](handoffs/BASE-03-工程骨架.md) | BASE-03 新工程骨架交接文档 | 9e570f2 | 2026-12-01 |
| 2 | [handoffs/MGMT-管理端扩展批次.md](handoffs/MGMT-管理端扩展批次.md) | 交接文档：管理端扩展批次（FR-M27／FR-M28 落地） | 171dcfe | 2026-12-01 |
| 3 | [handoffs/BASE-02-外部依赖申请清单.md](handoffs/BASE-02-外部依赖申请清单.md) | BASE-02 外部依赖申请清单（供甲方／DevOps 对外落实） | 3427843 | 2026-12-02 |
| 4 | [handoffs/FR-M29-访问策略与违例留痕.md](handoffs/FR-M29-访问策略与违例留痕.md) | 交接文档：FR-M29 访问策略与违例留痕落地＋FP 待挂缺口闭包 | 3427843 | 2026-12-02 |
| 5 | [handoffs/REP-24-代表页深化批.md](handoffs/REP-24-代表页深化批.md) | 交接文档：首批 24 代表页原型深化（REP-24 批次） | 6ecc8bf | 2026-12-02 |
| 6 | [handoffs/REP-97-非代表页深化批.md](handoffs/REP-97-非代表页深化批.md) | 交接文档：非代表页 FR 验收锚定深化（REP-97 批次） | ab9fa4d | 2026-12-02 |
| 7 | [handoffs/BASE-04-证据流水线部分交付.md](handoffs/BASE-04-证据流水线部分交付.md) | 交接文档：BASE-04 可复探证据流水线（不依赖外部实例部分） | a2e1032 | 2026-12-02 |
| 8 | [handoffs/Q-收敛呈批-决策包.md](handoffs/Q-收敛呈批-决策包.md) | 交接文档：Q-07／Q-10／Q-13／Q-14 收敛呈批决策包 | e55ffe5 | 2026-12-02 |
| 9 | [handoffs/BASE-04-PowerShell平行入口.md](handoffs/BASE-04-PowerShell平行入口.md) | 交接文档：BASE-04 PowerShell 平行入口（含零漂移／证据摘要共享化） | 3319c40 | 2026-12-02 |
| 10 | [handoffs/check-env-PS平行入口与BOM校验.md](handoffs/check-env-PS平行入口与BOM校验.md) | 交接文档：check-env PowerShell 平行入口＋.ps1 BOM 校验防线 | 41ddc4d | 2026-12-02 |
| 11 | [handoffs/CI-原型job零漂移对齐.md](handoffs/CI-原型job零漂移对齐.md) | 交接文档：ci.yml 原型 job 补零漂移步骤（对齐本地双入口） | e0e090e | 2026-12-02 |
| 12 | [handoffs/原型补首页布局-m01-22-home.md](handoffs/原型补首页布局-m01-22-home.md) | 交接文档 · 原型补首页布局（m01-22-home） | 4453eb7 | 2026-12-02 |
| 13 | [handoffs/Q-收敛呈批-执行预检.md](handoffs/Q-收敛呈批-执行预检.md) | Q-07／Q-10／Q-13／Q-14 收敛呈批 · 执行预检（锚点核实） | 8d83dca | 2026-12-02 |
| 14 | [handoffs/原型计数注释对齐与孤儿EXTRA清理.md](handoffs/原型计数注释对齐与孤儿EXTRA清理.md) | 交接文档 · 原型计数注释对齐＋孤儿 EXTRA 清理 | f4eb96c | 2026-12-02 |
| 15 | [handoffs/FR锚点完整性校验器-anchor-check.md](handoffs/FR锚点完整性校验器-anchor-check.md) | 交接文档：FR 锚点完整性校验器（anchor_check.py）接入证据流水线 | 07e7ea6 | 2026-12-02 |
| 16 | [handoffs/FP映射登记与规格包线校验.md](handoffs/FP映射登记与规格包线校验.md) | 交接文档：FP 映射登记校验＋规格包线回收（validate.py 入门禁） | b903af3 | 2026-12-02 |
| 17 | [handoffs/文档交叉引用校验-xref.md](handoffs/文档交叉引用校验-xref.md) | 交接文档：三件套交叉引用校验（delivery_gate xref） | 8754491 | 2026-12-02 |
| 18 | [handoffs/登记表行完整性与Q状态词表校验.md](handoffs/登记表行完整性与Q状态词表校验.md) | 交接文档：登记表行完整性＋Q 状态词表校验（docs gate 增补） | 9b146aa | 2026-12-02 |
| 19 | [handoffs/门禁序列变更文档时效性收尾.md](handoffs/门禁序列变更文档时效性收尾.md) | 交接文档：门禁序列变更后的文档时效性收尾（五份历史交接校订） | 4d8002d | 2026-12-02 |
| 20 | [handoffs/源码反硬编码审计修复-source.md](handoffs/源码反硬编码审计修复-source.md) | 源码反硬编码审计修复（第六批） | 09e30e2 | 2026-12-02 |
| 21 | [handoffs/源码反硬编码门禁化-anti-hardcode.md](handoffs/源码反硬编码门禁化-anti-hardcode.md) | 源码反硬编码门禁化（第七批） | 557ce79 | 2026-12-02 |
| 22 | [handoffs/前端健康检查测试锁-env口径与相对路径.md](handoffs/前端健康检查测试锁-env口径与相对路径.md) | 前端健康检查测试锁（第八批） | 9f63854 | 2026-12-02 |
| 23 | [handoffs/preview代理链路修复-serve-preview口径一致.md](handoffs/preview代理链路修复-serve-preview口径一致.md) | vite preview 代理链路修复（第九批） | 39e42e8 | 2026-12-02 |
| 24 | [handoffs/交接文档章节编号机检-handoff-numbering.md](handoffs/交接文档章节编号机检-handoff-numbering.md) | 交接文档章节编号机检（第十批） | af87a79 | 2026-12-02 |
| 25 | [handoffs/原型设计审计-design-audit.md](handoffs/原型设计审计-design-audit.md) | 交接文档：原型设计审计（design-audit）——全量 122 物理页＋契约机检门禁化 | 97534ad | 2026-12-02 |
| 26 | [handoffs/工作台布局自定义-FR-M30.md](handoffs/工作台布局自定义-FR-M30.md) | 工作台布局自定义（FR-M30 / CORE-07）交接文档 | 9f06fc3 | 2026-12-02 |
| 27 | [handoffs/门户首页重设计-分层入口.md](handoffs/门户首页重设计-分层入口.md) | 门户首页重设计——分层入口替代平铺按钮堆积 | bcd633a | 2026-12-02 |
| 28 | [handoffs/项目交接-2026-12-02.md](handoffs/项目交接-2026-12-02.md) | 项目交接 · hermitix-pmp（2026-12-02 21:40） | d0179e0 | 2026-12-02 |
| 29 | [handoffs/Q-收敛执行-Q7-Q10-Q13-Q14.md](handoffs/Q-收敛执行-Q7-Q10-Q13-Q14.md) | 交接文档：Q-07／Q-10／Q-13／Q-14 收敛执行（用户逐条裁决后全按甲案） | 9f536b6 | 2026-12-02 |
| 30 | [handoffs/门户角色卡去留-决策分析.md](handoffs/门户角色卡去留-决策分析.md) | 决策分析：门户首页「六角色卡」去留（用户 2026-12-02 待裁项） | 95687d1 | 2026-12-02 |
| 31 | [handoffs/门户角色卡删除执行-甲案.md](handoffs/门户角色卡删除执行-甲案.md) | 执行交接：门户角色卡删除（甲案） | 789b9b2 | 2026-12-02 |
| 32 | [handoffs/测试域按测试类型聚族修复.md](handoffs/测试域按测试类型聚族修复.md) | 执行交接：测试域按测试类型聚族修复（用户 2026-12-02 反馈直修） | efcf14b | 2026-12-02 |
| 33 | [handoffs/空间导航测试块按测试类型合并.md](handoffs/空间导航测试块按测试类型合并.md) | 执行交接：空间导航测试块按测试类型合并（用户 2026-12-03 00:00 指令直修） | 0a1e00f | 2026-12-03 |
| 34 | [handoffs/Q-收敛呈批-决策包-第二批.md](handoffs/Q-收敛呈批-决策包-第二批.md) | Q 收敛呈批·决策包（第二批：Q-09 / Q-11 / Q-12 / Q-15） | 2d16d92 | 2026-12-03 |
| 35 | [handoffs/Q-收敛执行-第二批.md](handoffs/Q-收敛执行-第二批.md) | 执行交接：Q 收敛第二批（Q-09 / Q-11 / Q-12 / Q-15，用户「继续」按四甲执行） | 2564ec3 | 2026-12-03 |
| 36 | [handoffs/dgate修复与纳入docs门禁.md](handoffs/dgate修复与纳入docs门禁.md) | 执行交接：dgate 存量 FAIL 修复与纳入 docs 门禁 | 19b2309 | 2026-12-03 |
| 37 | [handoffs/面包屑口径统一与m10-10动作序修复.md](handoffs/面包屑口径统一与m10-10动作序修复.md) | 执行交接：面包屑口径统一＋m10-10 动作序修复（历史遗留三项之二） | a887833 | 2026-12-03 |
| 38 | [handoffs/P0-P3视觉优先级逐页标注-甲案执行.md](handoffs/P0-P3视觉优先级逐页标注-甲案执行.md) | 执行交接：P0–P3 视觉优先级逐页标注（甲案执行） | 8681359 | 2026-12-03 |
| 39 | [handoffs/P级-交付任务对照-对账呈批.md](handoffs/P级-交付任务对照-对账呈批.md) | P 级 × 交付任务对照——对账呈批 | c91090f | 2026-12-03 |
| 40 | [handoffs/F1闭环-QA-01扩范围承接FR-M24.md](handoffs/F1闭环-QA-01扩范围承接FR-M24.md) | F1 闭环——QA-01 扩范围承接 FR-M24（甲案执行） | 9835b2c | 2026-12-03 |
| 41 | [handoffs/FR-M24分期口径三文档对齐.md](handoffs/FR-M24分期口径三文档对齐.md) | FR-M24 分期口径三文档对齐（F1 甲案收尾） | f10e815 | 2026-12-03 |
| 42 | [handoffs/平台管理回流落地页裁诀.md](handoffs/平台管理回流落地页裁诀.md) | 「平台管理」回流落地页裁诀（设计审计批待复查项闭环） | 2a1dd97 | 2026-12-03 |
| 43 | [handoffs/文档头状态行时效性清扫.md](handoffs/文档头状态行时效性清扫.md) | 文档头状态行时效性清扫（需求 v1.7／解法 v1.8／README） | 6f83cd2 | 2026-12-03 |
| 44 | [handoffs/外部输入催办清单-v1.md](handoffs/外部输入催办清单-v1.md) | 外部输入催办清单 v1（供甲方／DevOps 按节点落实） | 807becc | 2026-12-03 |
| 45 | [handoffs/外部输入催办清单-编制批.md](handoffs/外部输入催办清单-编制批.md) | 外部输入催办清单-编制批 | 807becc | 2026-12-03 |
| 46 | [handoffs/README验证章节与门禁现状对读.md](handoffs/README验证章节与门禁现状对读.md) | README验证章节与门禁现状对读 | cd99535 | 2026-12-03 |
| 47 | [handoffs/交接文档索引-生成器与台账.md](handoffs/交接文档索引-生成器与台账.md) | 交接文档索引-生成器与台账 | 8b1ea47 | 2026-12-03 |
| 48 | [handoffs/外部输入催办消息模板-v1.md](handoffs/外部输入催办消息模板-v1.md) | 外部输入催办消息模板 v1（按清单状态裁剪后发出） | 3fe90dc | 2026-12-03 |
| 49 | [handoffs/外部输入催办消息模板-编制批.md](handoffs/外部输入催办消息模板-编制批.md) | 外部输入催办消息模板-编制批 | 3fe90dc | 2026-12-03 |
| 50 | [handoffs/交接索引新鲜度校验挂门禁.md](handoffs/交接索引新鲜度校验挂门禁.md) | 交接索引新鲜度校验挂门禁 | c83a5bc | 2026-12-03 |
| 51 | [handoffs/全仓口径清扫-序号旧叙事Q对读.md](handoffs/全仓口径清扫-序号旧叙事Q对读.md) | 全仓口径清扫-序号自称/旧叙事/Q五处对读 | a2bfa88 | 2026-12-03 |
| 52 | [handoffs/环境清单登记台账-v1.md](handoffs/环境清单登记台账-v1.md) | 环境清单登记台账 v1（唯一环境事实落点） | 58dd6b1 | 2026-12-03 |
| 53 | [handoffs/环境清单登记台账-补建批.md](handoffs/环境清单登记台账-补建批.md) | 环境清单登记台账-补建批 | 58dd6b1 | 2026-12-03 |
| 54 | [handoffs/NFR可用性目标归属与未验登记.md](handoffs/NFR可用性目标归属与未验登记.md) | NFR可用性目标归属与未验登记 | c744716 | 2026-12-03 |
| 55 | [handoffs/handoffs层引用机检纳入D1.md](handoffs/handoffs层引用机检纳入D1.md) | 执行交接：handoffs 层引用机检纳入 dgate D1 | c442d01 | 2026-12-03 |
| 56 | [handoffs/三件套状态对读与核销链归位.md](handoffs/三件套状态对读与核销链归位.md) | 执行交接：外部输入三件套状态对读与核销链归位 | 6b9358e | 2026-12-03 |
| 57 | [handoffs/消息模板与催办清单措辞对读.md](handoffs/消息模板与催办清单措辞对读.md) | 执行交接：消息模板与催办清单措辞一致性对读 | f446625 | 2026-12-03 |
| 58 | [handoffs/解法与实施变更记录版本链补建.md](handoffs/解法与实施变更记录版本链补建.md) | 执行交接：解法与实施计划变更记录／版本链对读与补建 | 05f4901 | 2026-12-03 |
| 59 | [handoffs/README全面对读与CI第三入口补挂.md](handoffs/README全面对读与CI第三入口补挂.md) | 执行交接：README 全面对读、解法完整性复查与 CI 第三入口补挂 | 49ad99e | 2026-12-03 |
| 60 | [handoffs/BASE任务状态与批次交付对读.md](handoffs/BASE任务状态与批次交付对读.md) | 执行交接：BASE 任务状态字段与批次档案实际交付对读 | 39ff4fd | 2026-12-03 |
| 61 | [handoffs/BASE-02全文通读-外部依赖对读.md](handoffs/BASE-02全文通读-外部依赖对读.md) | BASE-02 全文通读与外部依赖三件套对读 | d5e66e0 | 2026-12-03 |
| 62 | [handoffs/消息模板与催办清单BASE-02措辞对读.md](handoffs/消息模板与催办清单BASE-02措辞对读.md) | 消息模板与催办清单 BASE-02 措辞对读（§5 改后同步批） | ed6411d | 2026-12-03 |
| 63 | [handoffs/工程模块通读与dgate-D1扩层.md](handoffs/工程模块通读与dgate-D1扩层.md) | 工程模块文档通读与 dgate D1 扩层（product/design-docs＋归档入口） | f3d524d | 2026-12-03 |
| 64 | [handoffs/工程模块技术基线核查-零drift.md](handoffs/工程模块技术基线核查-零drift.md) | 工程模块与技术基线核查（零 drift 留痕） | c001d62 | 2026-12-03 |
| 65 | [handoffs/原型P级分层权威抽查-全可机检.md](handoffs/原型P级分层权威抽查-全可机检.md) | 原型 P 级分层权威抽查与 §4.1 全可机检化 | b199435 | 2026-12-03 |
| 66 | [handoffs/测试域Maven模块化重构方案.md](handoffs/测试域Maven模块化重构方案.md) | 测试域 Maven 模块化重构方案（按测试类型独立 jar，不拆服务） | d9ed25b | 2026-12-03 |
| 67 | [handoffs/项目交接-2026-12-03.md](handoffs/项目交接-2026-12-03.md) | 项目交接 2026-12-03（全量快照，供接手人直接接管） | 5419f01 | 2026-12-03 |
| 68 | [handoffs/章程起草撤销与全局章程取证批.md](handoffs/章程起草撤销与全局章程取证批.md) | 章程起草撤销与全局章程取证批 | 31bc175 | 2026-12-03 |
| 69 | [handoffs/pri规则门禁挂载批.md](handoffs/pri规则门禁挂载批.md) | pri 规则门禁挂载批（§4.1 机械化规则并入原型门禁） | 1025db2 | 2026-12-03 |
| 70 | [handoffs/测试类型升格为域卡-原型呈现层.md](handoffs/测试类型升格为域卡-原型呈现层.md) | 执行交接：测试域按测试类型升格为域卡（原型呈现层，用户裁诀后直修） | a82c6e3 | 2026-12-03 |
| 71 | [handoffs/门户平级能力模块重构.md](handoffs/门户平级能力模块重构.md) | 执行交接：门户/侧边栏/空间导航重构成平级能力模块（用户连续修正后直修） | 3d6f2d3 | 2026-12-04 |
| 72 | [handoffs/外部输入催办消息-第1次-2026-12-04.md](handoffs/外部输入催办消息-第1次-2026-12-04.md) | 外部输入催办消息·第 1 次（双周常规催办，裁剪稿） | 14ded15 | 2026-12-04 |
| 73 | [handoffs/Maven方案Phase0三项登记批.md](handoffs/Maven方案Phase0三项登记批.md) | Maven 方案 Phase 0 三项登记批（实施计划重排收尾） | 249b677 | 2026-12-04 |
| 74 | [handoffs/解法3.3包结构约定登记批.md](handoffs/解法3.3包结构约定登记批.md) | 解法 §3.3 包结构约定登记批（在册待办 4 收口） | f52f3f7 | 2026-12-04 |
| 75 | [handoffs/项目交接快照当前态口径清扫批.md](handoffs/项目交接快照当前态口径清扫批.md) | 项目交接快照当前态口径清扫批 | d3312cc | 2026-12-04 |
| 76 | [handoffs/项目交接-2026-12-04.md](handoffs/项目交接-2026-12-04.md) | 项目交接 2026-12-04（全量快照，供接手人直接接管） | 330c3e3 | 2026-12-05 |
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

> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
