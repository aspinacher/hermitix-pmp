# 执行交接：dgate 存量 FAIL 修复与纳入 docs 门禁

> 日期：2026-12-03 01:10｜性质：用户「继续」无明确待办情形下推进剩余事项——先诊断并修复 `tools/doclint/dgate.py` 存量 FAIL，再将其纳入门禁管线。
> 起缘：dgate 工具存在但 docs 门禁序列未调用它（CI 与本地双入口均不查）——工具悬空即漏检缺口；且单跑现状为 FAIL（D1 broken=8／D8 bare-prefix=12）。

## 1. 任务目标

修复 dgate 两处存量误报（D1 假断链路径解析、D8 旧裸前缀误判现行页码），使 `python tools/doclint/dgate.py` 单跑 GATE PASS；并将 dgate 纳入 `scripts/verify-all.sh`／`verify-all.ps1`／`.github/workflows/ci.yml`／`README.md` 四处，docs 门禁由三步升四步，消除「工具存在但门禁不查」的漏检缺口。

## 2. 完成范围

改动文件（5 个 tracked，+20/-5）：

- `tools/doclint/dgate.py`（+17/-3）：新增 `resolve_ref()` 两段解析路径；`BARE_PAT` 负向预查增 `-` 并补注释
- `scripts/verify-all.sh`：docs 段序列加 `python tools/doclint/dgate.py`（delivery_gate→anti_hardcode→handoff_numbering→dgate）
- `scripts/verify-all.ps1`：同序列同步（保留 UTF-8 BOM，遵循本机 PS 5.1 硬约束）
- `.github/workflows/ci.yml`：新增 step「D-gate 文档结构校验」
- `README.md`：docs 门禁描述同步四步

不在本批范围：dgate 判据本身（D1～D8 维度定义）无变化，仅修解析层的两处误报；原型/前端/后端无联动。

## 3. 关键改动与决策

1. **根因一：D1 引用解析仅 base-relative**——`docs/` 内引用 `handoffs/` 或 `product/design-docs/` 等仓库其他目录时，按 base 拼成 `docs/handoffs/…` 误判断链（8 条全假断链，文件均存在）。修复＝新增 `resolve_ref(base_dir, tok)`：base-relative 优先，失败回退 `REPO_ROOT` 解析，两段都失败才判断；D1 两块（反引号指称＋markdown 链接）均改调，行为对真断链不变。
2. **根因二：D8 `BARE_PAT` 把现行页码当旧裸前缀**——原型页码形态为 `mNN-KK-slug`（如 `m01-19`），其中 `mNN` 是页码而非旧裸编号指称，原正则负向预查缺 `-`，误判 12 处。修复＝负向预查 `(?![0-9A-Za-z_`-])` 后随连字符即放行，并加注释写明判据口径（旧编号裸前缀须单独指称才判）。
3. **纳管口径一致化**：dgate 进入四处是同一序列同一命令，本地 bash／PS 双入口、CI job、README 文档描述同步，避免「本地查 CI 不查」再现。
4. **不改判据只修误报**：两处修复均收窄误报面，未放宽任何真实违规的检出（假断链与现行页码本就非判据对象）；反例阻断能力未动。

## 4. 验证方式及结果

- `python tools/doclint/dgate.py` 单跑 → `D1 files=5 linkrefs=18 broken=0 prov=6`／`D2~D6` 全 0 violation／`D8 bare-prefix=0`／`GATE: PASS`（exit 0）
- 全量管线 `bash scripts/verify-all.sh` → **证据 run-20261202T165556Z 四类 gate 全 PASS**：
  - docs：四步齐——`DELIVERY_GATE: PASS docs=3 FR=30 IR=17 NFR=11 Q=15 tasks=43 milestones=6 xref=0`；反硬编码 0（豁免 9 处均带理由）；`交接编号校验 PASS：handoffs/ 35 份连续`；dgate `GATE: PASS`
  - prototype：FR 锚点 30 全锚＋design_audit 122 页＋零漂移 126 文件 NONE
  - frontend：build ✓；backend：一次通过（本轮 maven-lockfile 抖动未复现）

## 5. 已知限制或风险

- maven-lockfile checksum mismatch 偶发 FAIL 属环境抖动特征（上批 run-20261202T163841Z 出现过、原样重跑即过），**不改锁文件**；后续遇到先原样重跑一次再定位。
- 旧基线三产物（`tools/requirements/`、两件 `requirements-traceability*.json`）仍在工作区未跟踪，按铁律永不提交，仅 git 历史可溯；门禁已将其排除在扫描范围。
- dgate 现在纳入 CI：Gitee 上 GitHub Actions 不触发（current origin），纳管的实际生效面＝本地双入口＋将来 CI 平台就绪后的配置即用。

## 6. 未完成事项

- 本批提交推送（收尾动作，见当批推送记录）。
- 既移交项不变：BASE-02 外部资源（IdP/MySQL/Kafka/依赖仓/负责人）；Q-11/Q-12/Q-15 按节点承接事实输入；P0–P3 页面层遗留（逐页标注/面包屑/m10-10）。

## 7. 后续接手所需上下文

- dgate 判据口径：D1＝文档引用存在性（含反引号指称与 markdown 链接双形态）；D8＝旧编号裸前缀；`resolve_ref` 是 D1 唯一解析入口（两段都失败才断链），新增强引用文件若要跳过校验走 `is_prov` 而非改 `resolve_ref`。
- docs 门禁现行序列＝`delivery_gate.py` → `anti_hardcode.py` → `handoff_numbering.py` → `dgate.py`，四处入口（sh/ps1/ci.yml/README）必须同步改。
- 全量复验命令：`bash scripts/verify-all.sh`（证据落盘 `.evidence/run-*`）；Windows 平行入口 `scripts/verify-all.ps1`（须 UTF-8 BOM 保存）。
- 当前分支 `rewrite/from-scratch`（Gitee）；提交前 `git status` 核对只有 tracked 5 文件入批，三件旧基线产物必须留在未跟踪区。