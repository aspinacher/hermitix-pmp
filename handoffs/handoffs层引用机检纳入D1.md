# 执行交接：handoffs 层引用机检纳入 dgate D1

> 日期：2026-12-03 04:20｜性质：用户「继续」无明确待办情形下推进剩余事项——第二批缺口 hunting 发现并闭合「handoffs/ 引用链无机检覆盖」缺口，顺带修复两处真实悬空路径。

## 1. 任务目标

把 handoffs/ 交接层的 `.md` 引用存在性纳入 dgate 门禁机检（此前只覆盖 docs/ 三件＋根 README/WORKSPACE），使「handoffs 文档引用不存在的文件」从人审盲区变为硬阻断；修复机检化过程中暴露的两处真实悬空路径；同步受影响的口径载体描述。

## 2. 完成范围

- `tools/doclint/dgate.py`：D1/D1b 检查扩展至 handoffs/ 层；新增示意/命令文本/行级示例词三类豁免；D3/D4/D6/D8 显式限定 docs 层（handoffs 与 README/WORKSPACE 同款排除）。
- `handoffs/门户角色卡删除执行-甲案.md`、`handoffs/项目交接-2026-12-02.md`：两处指向 `product/design-docs/design-index.md` 的引用补全 `product/` 前缀（原文以 protos cwd 相对短路径书写，从 handoffs/ 视角断链；此前 dgate 不扫 handoffs 故从未暴露）。
- `README.md`（根）第 72 行括注、`tools/doclint/README.md` 覆盖面与判定式摘要表：口径同步。
- 探针脚本留存 `.tmp/probe_d1_handoffs.py`（git 忽略区，可复现本批扫描）。

不在本批范围：dgate 判据维度定义（D1～D8 语义）无变化；docs/ 三件文档、原型、前端、后端零改动；`scripts/verify-all.sh`／`.ps1` 入口命令不变（dgate 调用语句原地生效，行为扩展不改变序列）。

## 3. 关键改动与决策

### 3.1 探针先行：缺口真实存在且已定性

探针复用 dgate 既有解析逻辑（`is_prov`/`resolve_ref`/`exists_in_repo`，import 门禁本体而非复制）扫 handoffs/ 55 篇（README 索引在内）247 个 `.md` 引用：**7 个 broken，定性为 2 真实悬空＋5 误报形态**：

- 真实悬空×2：指向 `product/design-docs/design-index.md` 的生成物引用漏 `product/` 前缀（写作 protos cwd 相对短路径）——两篇历史文档从 handoffs/ 视角断链；
- 误报形态×5：`xxx/design-index.md`（方法论示例占位）、`docs/03_领域设计/…页面交互总览-v1.md`（废弃路径省略示意）、`handoffs/zz-tmp-probe.md`（反向测试反例文件名）、`git checkout -- docs/xxx.md` 与 `git checkout -- docs/01_需求文档/需求文档-v1.md`（反例手法备忘中的命令文本）。

这正是 NFR 批人工审计（43 路径核验零悬空）的盲区——人审只核「完整路径可解析」，对示意/命令文本形态无判定框架。

### 3.2 三层豁免设计（is_prov 扩展＋行级上下文）

- **is_prov 新增**：token 含空格（命令文本）、省略号 `…`/`...`（路径缩写）、`xxx` 占位段——均非真实可解析路径。docs 层本无这些形态，行为不变。
- **行级示例词豁免**（PROV_CTX_WORDS：示例/示意/占位/反例/反向测试/假想/虚构/假设/假阳性/样例/demo）：防「反例文件名」误报，**行级窗口而非前后 80 字符**——初版前后 80 窗口把后行示例词提前用于本 token（反向测试时真实悬空反被误豁免，FAIL 未触发，实测发现），且宽词「反向」会命中远处标题；行级＝只判 token 所在句。
- D2～D8 对 handoffs 不适用的理由：D3 中文词干／D4 版本后缀与 handoffs 现役命名（`BASE-02-外部依赖申请清单.md` 等）天然冲突；D2 只遍历 docs 目录树；D5 卫星规制、D6 旧路径禁引为 docs 专属；D8 旧编号裸前缀对 handoffs 的 mNN-KK 页码形态虽已负向排除，但管辖权归 handoff_numbering.py，一并显式排除。

### 3.3 修复而非豁免两处真实悬空

若为「保 PASS」把两处也加豁免，机检即失去对同类缺陷的敏感性——豁免清单只收形态判定（命令/示意），不收具体文件。两处历史文档路径属校订性质（与 dgate 修复批、README 对读批的路径修复同性质），不违背「历史文档只追加校订不追溯改写」（该纪律针对状态叙述回溯，非路径笔误）。

## 4. 验证方式及结果

- 探针正跑：handoffs 55 篇 247 refs / 44 prov / 7 broken（定性依据）。
- dgate 单跑（修后）：`D1 files=60 (docs=3 handoffs=55 extra=2) linkrefs=273 broken=0 prov=63`，D2～D8 全 0，GATE: PASS（exit 0）。
- 反向阻断（造 `handoffs/zz-d1-probe.md` 三形态探针，跑完即删）：真实悬空 `product/design-docs/不存在的页-v1.md` → **BROKEN 精确点名、exit=1**；同行「反向测试反例」语境的 `handoffs/zz-no-such.md` → 豁免；`git checkout -- docs/假文件-v1.md` 命令文本 → 空格豁免。FAIL 精确性三态全部符合预期。
- 全量管线 `bash scripts/verify-all.sh` → **四类 gate PASS**（证据 run-**20261202T201104Z**）：docs 五步（DELIVERY_GATE PASS FR=30/xref=0＋反硬编码 0＋handoffs 编号连续＋索引 55 行新鲜度＋dgate PASS）；prototype 六步（FR 锚点 30 全锚＋design_audit 122 页＋零漂移 126 文件 NONE）；frontend build；backend 一次通过。
- evidence_summary.py 不解析各 gate stdout（按 argv 取退出码），D1 stat 行格式变更不破证据链——已核实无下游解析方。

## 5. 已知限制或风险

- 行级上下文豁免对「同一行内既有真实引用又有示例词」的混合语境保守偏向豁免（宁漏不滥）；此类行本身罕见，出现时漏拦代价大于误拦代价（误拦会无谓阻断 CI）。
- 词表现收「反向测试」而非宽词「反向」：未来若出现其他示例措辞（如「假设场景」以外的行文），需回表补词；补词只扩 PROV_CTX_WORDS，不动解析逻辑。
- handoffs/README.md 索引台账的 markdown 链接行（`[handoffs/x](handoffs/x)`）经 base-relative 失败后回退仓库根解析，当前 55 行全部可解析;每批新篇入库即自动进入 D1 覆盖，无需额外动作。

## 6. 未完成事项

- 无本层未完成项。外部输入依赖不变：T0 评审落环境负责人与 CI 平台选型、Q-11 四项数值 W16 前给定后回填 NFR 表并撤「未验」注记、OPT-01 条件批准逐项、环境台账按流程回填。

## 7. 后续接手所需上下文

- 门禁口径：docs 五步序列不变（delivery_gate→anti_hardcode→handoff_numbering→handoff_index --check→dgate）；dgate 覆盖面＝docs 六册（D1～D8 全）＋handoffs/（仅 D1）＋README/WORKSPACE（仅 D1）。描述载体＝根 README 第 72 行括注＋`tools/doclint/README.md` 覆盖面与判定式摘要表（本批已同步）。
- handoffs 层机检三件套分工：`handoff_numbering.py`（编号连续）／`handoff_index.py --check`（索引新鲜度）／`dgate.py` D1（引用存在性，本批起）。
- 复现命令：`python .tmp/probe_d1_handoffs.py`（探针扫描）／`python tools/doclint/dgate.py`（门禁本体）／反向手法＝在 handoffs/ 造含真实悬空引用的临时文件后单跑 dgate，验完即删。
- 本批提交后 handoffs 将增至 55 篇（含 README 索引共 56 个 .md），索引行数须由 `handoff_index.py` 重跑后提交（提交后须重跑的纪律不变）。