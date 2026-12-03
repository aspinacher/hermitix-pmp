# pri 规则门禁挂载批（§4.1 机械化规则并入原型门禁）

- 日期：2026-12-03
- 类型：门禁增强（判据落地；不改规格数值、不改原型产物）
- 触发：项目交接 §3.4 待办 3（独立批次，无外部依赖、无用户裁决卡点）
- 上游批次：`5414392`（章程撤销与全局章程取证批·索引转正）

## 1. 任务目标

把页面布局规范 §4.1「机械化规则」从人工同步升级为门禁机检：manifest 逐页 pri 必须可由 §4.1 规则级联解释；规则悬空引用、无出处页、档位与级联不符、声明分布/总量漂移全部可阻断——pri 漂移不再依赖人工同步。

## 2. 完成范围

- 新增 `product/prototypes/tools/pri_rules.py`（规则机检单一实现）；
- `product/prototypes/tools/validate.py` 挂载（legality 检查之后调用；build 步不改，不复制逻辑）；
- 文档载体三处同步：`scripts/verify-all.sh` 头部注释、`README.md` §命令清单步骤描述、`product/design-docs/page-layout-spec.md` 状态行；
- 项目交接快照 §3.4 待办 3 关闭＋计数更新；本地记忆同步（当日日志、MEMORY.md，git 忽略不入提交）。

## 3. 关键改动与决策

| # | 载体 | 改动 | 理由 |
|---|---|---|---|
| ① | pri_rules.py（新） | 解析 `product/design-docs/page-layout-spec.md` §4.1 文档原文：八条级联（R1／R2a-c／R3a-b／R4a-b）＋四类断言（悬空引用／无出处页／档位与级联定格不符／声明分布与总量漂移） | 判据单一真源＝spec 文档，工具内不内联规则副本——改规则＝改文档、门禁即按新文档校验 |
| ② | validate.py | import pri_rules＋main() 在 pri legality 断言后调用；docstring 增补新校验项 | 挂载点＝原型第二步（build 已查 legality；规则级联归验收步；单一调用点，不与 build 复制实现） |
| ③ | 两种域条款分别处理 | 「域 ∈ {…}」集合型域规则（R1：M05×4＋M18×2＝6 个 P3 页无明列）按域展开；「M09/M12/M16 域页」类域条款（R3a）不展开 | R3a 若按域展开会先于 R4 误夺域内配置页（如 m12-05 按 R4b 定格 P2）；与 2026-12-03 抽查批审计脚本模型一致；R3a 页面由 R3b 明列＋覆盖机检兜底 |
| ④ | 结构性不变量机检 | CANONICAL_ORDER 级联顺序（先匹配先定格语义：R1 条件排除必须先于 R2 跨层提级）；父规行禁携内容、子规必须挂父规 | 级联顺序是语义不是排版；规则条目增删＝结构性变更，须同步 CANONICAL_ORDER 并出决策记录后放行 |
| ⑤ | 三处文档载体 | verify-all.sh 注释与 README 步骤描述「EXTRA 规格」→「EXTRA 规格＋§4.1 pri 规则机检」；spec 状态行记挂载事实 | 步骤范围变了，描述载体须同源（门禁先审己；序列未变故不动四载体同步清单） |

**新页纪律（门禁强制点）**：新增物理页必须显式登列 §4.1 规则条目，不默认继承域档——这是设计裁定的显性化（此前靠人工记得）。

## 4. 验证方式及结果

- 基线：pri_rules.py 单跑 PASS（122 物理页全部有规则出处、级联八条齐全、分布 P0 35/P1 45/P2 36/P3 6 与声明一致、规则引用零悬空）；validate.py 全量 122/122 PASS；
- 六向反向实测（脚本 `.tmp/pri_gate_reverse_test.py`，git 忽略；每项改后必还原、还原后复跑基线）：

| # | 注入漂移 | 阻断消息（精确点名） |
|---|---|---|
| T1 | manifest 翻档（m01-08 P1→P2） | pri 与 §4.1 级联定格不符 1 页：`[('m01-08', 'P1', 'P2')]` |
| T2 | 规则撤页（R3b 删 m19-02） | 物理页无 §4.1 规则出处：`['m19-02']` |
| T3 | 规则悬空引用（R2b 加 m99-99） | §4.1 规则引用不存在的物理页：`['m99-99']` |
| T4 | 声明分布漂移（P0 35→34） | §4.1 声明分布与 manifest 实算不符（逐项列出） |
| T5 | 级联缺条（删 R4b 行） | 级联顺序与结构性不变量不符（实际序 vs 期望序全列） |
| T6 | 总量声明漂移（共 122→121） | §4.1 声明总量 121 与 manifest 实算 122 不符 |

- 全量验证：run-20261203T134206Z 四类 gate 全 PASS＋零漂移 126 文件 NONE（原型步输出「视觉优先级规则机检 PASS」）；docs 五步复跑（本篇入库后）PASS：delivery_gate FR=30/IR=17/NFR=11/Q=15/tasks=43/milestones=6 xref=0、反硬编码 38 文件 0 命中、handoff_numbering 70 份文档 1..N 连续、handoff_index --check 69 行与 69 篇一致、dgate GATE PASS（files=83＝docs 3＋handoffs 70＋extra 10，linkrefs=363 broken=0，D6/D8=0）；
- **坑（门禁先审己实例）**：首版比对键直接用 manifest file 全名（m01-01-login）对规则页代号（m01-01），122 页全数误报悬空——归一招页代号（CODE_RE）后基线即过。教训：跨文档比对先归一键形态，再谈对错。

## 5. 已知限制或风险

- 反硬编码机检范围（tools/srclint/anti_hardcode.py SCANS：orbit／web／scripts／.github，明确「不含 tools/ 判据载体自身」）不含 product/prototypes——pri_rules.py 不在反硬编码扫描内，属既定范围非缺口；如需覆盖原型 tools 须单独评估误报面，不默认扩。
- §4.1 与 test-domain-layering-persona.md §2 的域级 L1–L4 ↔ P 映射未机检（跨层提级与域内分层使域级等式不成立，仍靠人工）；域条款已由覆盖机检兜底。
- R2b 跨层提级适用域只明列三页——新增执行证据页仍须人工补列（既有观察项，未随本批消除）。

## 6. 未完成事项

- 待办 2/4/5 见项目交接 §3.4（测试域 Phase 0 口径确认／包结构约定／外部催办）；
- 提交与推送核实（本文件落盘后执行，哈希回填当日日志）。

## 7. 后续接手所需上下文

- 门禁入口：validate 步自动执行；单独跑＝python product/prototypes/tools/pri_rules.py；判据＝page-layout-spec.md §4.1 文档原文（工具不持副本）。
- 改 pri 的两条正规路径：① 改 manifest 某页 pri → 同步 §4.1 规则或声明分布（否则 T1/T4 类阻断）；② 改 §4.1 规则条目（增删＝结构性变更，须同步 CANONICAL_ORDER 并出决策记录）。
- 纪律锚点：.workbuddy/memory/MEMORY.md（本批已登记 pri_rules 门禁）＋当日日志。