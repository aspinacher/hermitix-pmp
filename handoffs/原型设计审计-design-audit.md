# 交接文档：原型设计审计（design-audit）——全量 122 物理页＋契约机检门禁化

> 日期：2026-12-02｜任务：用户指令「对原型设计进行审计」｜分支：`rewrite/from-scratch`｜起始基线：`af87a79`

## 1. 任务目标

对 `product/prototypes/` 全部 **122 个物理页**做超越既有五步原型门禁（build/validate/verify_output/anchor_check/zero_drift）的**设计层审计**：以 `product/design-docs/page-layout-spec.md`（L0/L1 壳、四模板、四态、P0–P3、壳要件、禁则）与 `design-style.md`（顶栏/侧边栏结构、状态演示器、组件规范、走查可达性）＋`management-portal-design.md`（L0/L1 页面区隔）为判据契约，`manifest.py` 为页面清单单一真源；产出分级问题清单，直修不涉需求口径的缺陷，门禁未覆盖的契约不变量固化为新 gate 步骤防回归。不触碰三件套（docs/）与 Q 收敛决策，不依赖外部环境。

## 2. 完成范围

- **全量机械审计**：122 页×15 维探针（`.tmp/audit_probe.py`，一次性工具不入门禁）：data-page/title/h1/page-foot 字段一致性、四态演示区块、侧边导航覆盖、相关页区块唯一性、代表页标记、顶栏角色/状态器、主操作 Primary 纪律（span 配平法定位 overlay/演示态）、HTML 标签配平、导航分组结构、FP 待挂/待建残留标记。
- **文档契约复核**：三份设计契约逐条比对实现（页数/壳要件/模板映射/四态/顶栏要素/图标口径）。
- **直修缺陷 6 类**（见 §3）+ **新 gate 一步**（`design_audit.py`，七项不变量）接入三入口＋ci.yml＋README，BASE-04 两份历史交接补「三续校订」块。
- **修复后复扫**：探针问题页 0；四门禁＋新门禁双入口全 PASS；零漂移复核一致。

## 3. 关键改动与决策

### 3.1 直修缺陷（均不涉需求口径，无需甲方决策）

| # | 缺陷 | 影响面 | 修复 |
|---|---|---|---|
| A | **7 页侧边导航孤儿**：m04-01..03／m05-01..04 路由为 `/settings/*`，被域组导航的 settings 路由过滤条件排除，而「平台设置」组只收 M01/M02/M03 域——七个物理页在**全部 122 页的侧边导航中不可达**（仅相关页/body 链接可达） | 全站导航 | `render.py` `side_nav` 改按「平台设置族」谓词排除（`dom ∈ SETTINGS_DOMS 且 route /settings`），M04/M05 回归 F6「集成与横切（通知/集成/追溯）」——design-style §2 侧边栏六域组口径；导航总数 122 校验 |
| B | **6 页相关页区块重复**：custom body 自带 `page-links`，模板又按 EXTRA links 渲染一份（m01-05/06/19/20/22、m19-01） | 6 页 | 删除 body 内区块（位置统一收口到模板：demo stack 之后、page-foot 之前）；m01-06/19/22 三页把 body 独有链接合并进 EXTRA links（全部项目/工作台/我的权限），无链接丢失 |
| C | **主操作 Primary 超编**：34 个 form 页同时有动作条 Primary＋表单提交 Primary（其中 21 页动作条还含与表单重复的「保存/提交」字样）；m07-03 验收单 4 个 Primary（挂载需求＋3×行内签收） | 35 页 | ①form 页动作条渲染为全次级（`actions_html(with_primary=False)`），唯一 Primary 归表单提交；②21 页 EXTRA 动作条删除重复保存/提交项（表单提交仍在，动作不丢失）；③m07-03 行内「签收」降次级，页面唯一 Primary＝挂载需求 |
| D | **HTML 标签未闭合**：`bodies/m01-22-home.html` persona 矩阵表头 `<tr>` 缺 `</tr>`（浏览器容错渲染正常，但文档不合规） | 1 页 | 补 `</tr>`；20 个 custom body 全量配平复扫零违例 |
| E | **顶栏缺「平台管理」回流**：page-layout-spec §1 要求 L0 平台层顶栏左侧提供回流，实现无此要素 | 全站顶栏 | `topbar()` 增 `plat-mgmt` 链接 → `m01-11-system-info`（L0 平台管理面落地页，management-portal-design §页面区隔）；target 选择为本批设计裁诀，记录待复查 |
| F | **空间切换器位置漂移**：design-style §2 与 page-layout-spec §1 均要求「顶栏右侧出现空间切换器」，实现在侧边栏 space-head | 空间壳页 | 切换器移入顶栏 top-right（space 页 `topbar(space=True)`），侧栏保留「项目空间」标签；app.css `.space-switch` 已有样式复用 |

### 3.2 文档口径修复（实现为权威的漂移）

- `page-layout-spec.md` §5：`data-demo-state` 四态表述「空态/少量/满载/异常」与实现（正常/加载中/403/空态，design-style §2 同）不符 → 改为实现口径并注明由顶栏状态演示器驱动。
- `page-layout-spec.md` §2：补 kind↔四模板映射表（list→T1、detail→T2、form/custom 流程态→T3、monitor/timeline→T4 子形态）——原四模板表与 manifest 六值 kind 无映射，判据不可机检。
- `design-style.md` §5：图标口径补「内联 SVG **或排版符号**（⚠ ◌ ‹ ▾ ✕ ⌘），判据为不依赖外网 CDN、离线可开」——实现零 SVG（122 页全排版符号），意图已满足，明确两种形态均合规。
- `design-style.md` §5「每页 header 注记所属域」落地：`page_html` head_tags 增 `tag-dom`（app.css 增 `.tag-dom`）；实现原先只有 page-foot 带所属域。

### 3.3 新门禁步骤（防回归）

`product/prototypes/tools/design_audit.py`，prototype gate 第六步（anchor_check 之后、zero_drift 之前），判据全部由 manifest 推导、不硬编码页数：

1. 非空间壳页侧边导航覆盖全部物理页（防空孤儿回归）；
2. 相关页区块 ≤1（模板/body 不重复）；
3. 主操作区（page-head＋db-normal，去 overlay 与其它演示态）Primary ≤1；
4. HTML 标签配平；
5. `<title>`＝「{manifest title} · hermitix orbit 原型」；
6. `data-page`＝文件名主干；
7. 页头 `tag-dom` 存在。

空间壳页按设计用二级导航（design-style §2）不适用全量判据；NO_SHELL 两页只校验 title＋配平（与 verify_output 同口径）。接入：`scripts/verify-all.sh`、`scripts/verify-all.ps1`、`.github/workflows/ci.yml`（prototype job）、README「验证」节；四类门禁类别与四 job 结构不变。

## 4. 验证方式及结果

- **修复前后对比**：探针 122 页扫描——修复前「侧边导航缺 7 页（全 122 页）／重复相关页 6 页／Primary>1 35 页／1 处标签未闭合」；修复后 **问题页 0**（唯一存量项＝零 SVG 排版符号，已在 design-style 明确合规）。
- **新门禁反例三连阻断实测**（改生成页→FAIL→重建恢复→PASS）：①删除 m01-22-home 一条 F6 导航锚点→FAIL「侧边导航缺 1 页 ['m04-01-channels']」；②body 后复制一个 page-links→FAIL「相关页区块重复 2 处」；③`</tbody>` 删闭合＋data-page 改名→FAIL「未闭合 <tbody>／data-page 与文件名不一致」。
- **原型四门禁＋新门禁**：verify_output PASS（122 页、死链 0、外网 0、壳要件齐备）；anchor_check PASS（FR 29 条双向、FP 72 种登记、无锚点页 0）；validate 122/122；design_audit PASS（七项不变量）；zero_drift 126 文件一致。
- **双入口全量证据流水线**：bash `run-20261202T100552Z` 四 gate PASS；PS `run-20261202T100641Z`／`run-20261202T100725Z`（接线后复跑）四 gate PASS、EXIT=0；docs gate 三步 PASS（FR=29/NFR=11/tasks=42、xref=0）。
- **负向口径不变**：全页面无外网资源依赖（grep http(s) 属性引用 0）；反硬编码门禁不受原型影响（SCANS 不含 product/prototypes，原型演示数据按设计契约声明为虚构样例，边界明确非缺陷）。

## 5. 已知限制或风险

- **平台管理回流 target 选择**（m01-11-system-info）为本批裁诀：page-layout-spec 只规定「顶栏左侧提供回流」未指定落地页；若产品期望落到权限目录/门户，改 `render.py topbar()` 一处即可（全站重生效）。
- **Primary 纪律判据**为主操作区计数（含 page-head 动作条＋db-normal，去 overlay/其它演示态）；custom 页手搓区由 body 作者自控，后续新增 custom 页若超编将被新 gate 阻断（需显式决策，属预期）。
- 原型演示数据（example.com URL、虚构账号）位于 anti_hardcode SCANS 之外——设计文档已声明「全部数据为虚构演示样例、禁则第 5 条不当作真实业务验收」，此为有意边界，非缺陷；若要将演示数据也纳入反硬编码扫描，需先定演示值豁免机制（不在本批）。
- 审计探针 `.tmp/audit_probe.py` 为一次性工具，未入门禁；其可机检部分已由 `design_audit.py` 承接（导航/重复区块/Primary/配平/title/data-page/域注记），主观走查部分（模板形态语义、persona 定制深度）未自动化。

## 6. 未完成事项

- **P0–P3 视觉优先级标注缺位**（待用户/甲方确认后实施）：page-layout-spec §4 定义 P0 主链操作页／P1 高频查询／P2 辅助配置／P3 条件包（M18 问卷、M05 开放集成等），但 122 页无系统性 P 级标注。建议按规则派生（主链 FR 页＝P0、list/统计＝P1、settings/字典/模板＝P2、条件范围域＝P3）落 manifest `pri` 字段＋页头 tag——涉及交付优先级语义，待确认。
- **面包屑口径内部矛盾**（design-style §2 壳图全局面包屑 vs §3 组件表「空间壳内启用」）：实现为全站启用（原型导航更有用），本批按实现口径保留，待设计文档下次修订时统一。
- m10-10-cases-batch 动作条首项为「下载模板」而页面主操作为「开始导入」——EXTRA 排序即按钮序，属撰稿观察项，未改。
- 既有全局未决不变：Q-07/Q-10/Q-13/Q-14 收敛待用户逐项决策；BASE-02 八项外部依赖待甲方指派。

## 7. 后续接手所需上下文

- 本批提交后基线：`git log --oneline -1`（handoff 同提交，`git ls-remote` 核实远程头一致）。
- 判据契约：`product/design-docs/page-layout-spec.md`、`design-style.md`、`management-portal-design.md`、`test-domain-layering-persona.md`；页面清单单一真源 `product/prototypes/tools/manifest.py`（127 行＝122 物理＋5 共页）。
- 新门禁单一实现 `product/prototypes/tools/design_audit.py`；prototype gate 现六步：`build→validate→verify_output→anchor_check→design_audit→zero_drift`（三入口＋ci.yml 逐条对齐）。
- 审计一次性探针在 `.tmp/audit_probe.py`（git 忽略，仅本机复扫用）。
- 修复涉及文件：`product/prototypes/tools/render.py`（导航分组/顶栏/域注记/Primary 纪律）、`spec_f1.py`（links 合并 3 处）、`spec_f2..f5.py`（21 处动作条去重）、`bodies/` 6 文件（page-links 移除＋签收降级＋tr 闭合）、`assets/app.css`（.plat-mgmt/.tag-dom）、四份设计文档口径、`scripts/verify-all.sh`、`scripts/verify-all.ps1`、`.github/workflows/ci.yml`、`README.md`。
- 恢复纪律：任何对 render.py/manifest/spec 的后续修改后，必须重跑 `python product/prototypes/tools/design_audit.py` 与双入口流水线；PS 5.1 本机 `.ps1` 保持 UTF-8 BOM。