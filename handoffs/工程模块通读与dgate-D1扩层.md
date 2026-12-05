# 工程模块文档通读与 dgate D1 扩层（product/design-docs＋归档入口）

- 日期：2026-12-03
- 类型：门禁扩层＋断链修复＋口径同步
- 批次证据：`run-20261203T044724Z`（verify-all 四类 gate PASS＋零漂移）

## 1. 任务目标

候选批「工程模块 README 通读」实施中转为两个实质发现的处理：① `product/design-docs/` 6 份现行设计文档（含域级分层真源 layering-persona、design-index）处于 dgate D1 覆盖盲区；② `_doc-archive-2026-11-27/README.md` 引用 docs/ 下的《重构过程档案-v2》已随 `e1390e4` 基线重建移除，归档入口引用悬空同样在盲区。目标：D1 扩层覆盖两处新载体＋修复暴露的真实断链＋同步描述载体。

## 2. 完成范围

- `tools/doclint/dgate.py`：D1/D1b 检查范围扩展（`ARCHIVE_ENTRIES` 常量＋`PRODUCT` 树纳入），D8 对 product 层显式豁免；
- `product/design-docs/requirements-summary.md`：authority 块重写（4 处死链改现行真源＋归档溯源）；
- `product/design-docs/page-layout-spec.md`：1 处相对路径笔误修复；
- 同步载体：根 README 72 行（两层→三层）、tools/doclint/README.md（封面概述段/D1 表行/D8 表行三处）。

## 3. 关键改动与决策

| # | 文件 | 改动 | 理由 |
|---|---|---|---|
| ① | dgate.py | `ARCHIVE_ENTRIES`＋`PRODUCT` 纳入 iter_md；D1/D1b 双循环加归档入口出处型豁免；D8 豁免扩展至 `product/design-docs/` | 两载体均为现行/入口级文档，此前引用断链无机检。反向实测：豁免前 11-27 README 引用的重构过程档案-v2 档必判 broken（exists_in_repo=False 且 is_prov=False），证明机检真实覆盖而非空转；归档区禁改禁增，该引用属「归档内溯源叙述」按出处型豁免（与 is_prov 既有精神同构：说明性指针不承担现行规格职责） |
| ② | dgate.py D8 | product 层（mNN manifest 页码代号）显式 continue | 实测误报 7 条（management-portal-design 的 m06/m07/m08 等小写页码代号被旧编号正则命中）；D2-D8 本为 docs 目录结构专属，product 扁平文件不适用 |
| ③ | requirements-summary.md §头 authority | 4 处死链（旧 19 域/78 FP/120 页体系 authority，四件均不在归档树、git 历史可溯）改为：现行 authority＝`docs/01_需求文档/需求文档-v1.md`（30 FR）＋manifest/`design-index.md`（122 页）＋`docs/02_方案文档/解决方案-v1.md`；旧 authority 以批号文字溯源（2026-11-25 归档，见 `_doc-archive-2026-11-25/README.md`），旧数字持账为 Stage-2 史料 | 该文档系原型 Stage-2 现行输入（§6 续记至 2026-12-01 FR-M29 裁决闭环，被 handoffs 与 design 链引用），不能整体归档；死链不可留，但删除溯源会丢失 authority 演进证据，故改「现行指针＋归档批号溯源」双行结构 |
| ④ | requirements-summary.md §6 | 「78 FP 全集（[功能点口径说明-v1.md](../..) §1）」死链改纯文字＋归档注＋现行口径指针 | 同 ③ |
| ⑤ | page-layout-spec.md | design-docs/ 前缀写法→design-index.md（同目录直引） | 笔误型真实断链：自身在 design-docs 目录内多写一级前缀，base-relative 与仓库根双解析均失败 |

## 4. 验证方式及结果

- 反向实测（Python 内联调 dgate 模块）：两归档入口确在 iter_md 范围；重构过程档案-v2 档 exists=False 且 is_prov=False——豁免前必 FAIL，证明扩层真实生效；D8 收窄后 product 7 条误报清零。
- dgate 复跑：`D1 files=76 (docs=3 handoffs=63 extra=10) linkrefs=336 broken=0 prov=85 GATE: PASS`（files 较扩层前 +7）。
- 全量 `bash scripts/verify-all.sh`：四类 gate PASS＋零漂移（run-20261203T044724Z）；中途一次 docs FAIL（run-044708Z）系上批提交后索引滞留标记未刷，按规程重跑 `handoff_index.py` 后自愈——滞留检测机制正常运作的证据。
- README/doclint README 三处描述与脚本行为逐字对齐（入口脚本无旧「两层」措辞残留，已 grep 确认）。

## 5. 已知限制或风险

- 归档入口的引用豁免为整类豁免（入口内任何 .md 引用均按出处型放行）：入口是说明件、禁改，该语义代价可接受，但若未来在入口写入指向真实应存在文件的引用，不会被断链机检发现——入口整类只读的性质使该风险极低。
- requirements-summary §1/§2/§6 的旧口径数字（19 域/125 行/120 页/78 FP）作史料持账保留，与现行 30 FR/122 页并存；读者须以 authority 头行为准，存在误读旧数字的可能（已在 authority 行显式声明「现行数字以 docs 三件与 manifest 实算为准」）。

## 6. 未完成事项

- hermitix-orbit/hermitix-web 两工程模块无 README：monorepo 单一 README 模式下不构成缺陷，未新建（按不主动创建文档纪律）。
- 剩余断链存量：本批已清零 product 层；`_doc-archive` 深层的旧文档互引不在机检范围（禁改区，按设计不检）。

## 7. 后续接手所需上下文

- D1 覆盖层口诀：docs（D1–D8 全套）／handoffs（仅 D1，D2–D8 专属不适用）／product/design-docs（仅 D1/D1b，D8 对 mNN 页码代号豁免）／归档入口 ×2（D1 范围内、引用出处型豁免）／EXTRA＝根 README＋WORKSPACE。
- 核销链口令与 dgate 层口诀已同步至 tools/doclint/README.md 封面段与 D1/D8 两表行，改 dgate.py 行为须同步该三处＋根 README 72 行。
- 全量判定数据：`run-20261203T044724Z`。