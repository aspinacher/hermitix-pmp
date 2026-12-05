# 交接文档：BASE-04 可复探证据流水线（不依赖外部实例部分）

> 日期：2026-12-02｜任务：BASE-04（部分交付）｜分支：`rewrite/from-scratch`｜起始基线：`ab9fa4d`
> 性质：工程流程交付；不宣称 BASE-04 完整就绪
>
> **2026-12-02 校订**：prototype gate 序列当日扩展为 **build→validate→verify_output→anchor_check→zero_drift 五步**（`validate.py` EXTRA 规格包线校验、`anchor_check.py` FR 登记表↔页面＋FP 挂点登记双向校验，均入门禁三入口＋ci.yml）。本文所列当时序列为历史记录；现行口径以 README「验证」节及 `handoffs/FR锚点完整性校验器-anchor-check.md`、`handoffs/FP映射登记与规格包线校验.md` 为准。
>
> **2026-12-02 续校订**：docs gate 当日在交付物校验后增第二步 `python tools/srclint/anti_hardcode.py`（源码反硬编码门禁：端口/主机/URL 字面量须带行内 `hardcode-exempt: <理由>` 标记，判据实算零硬编码清单），docs gate 现为两条命令；四类门禁类别与四 job 结构不变，「本地流水线与 ci.yml 逐条对齐」不变量仍成立（ci.yml deliverables job 同步增步，bash／PS 两入口同批修改）。本文 §2 所摘 docs gate 单命令为历史记录。
>
> **2026-12-02 再续校订**：docs gate 当日再增第三步 `python tools/doclint/handoff_numbering.py`（交接文档章节编号机检：`handoffs/*.md` 的 `## N.` 标题须 1..N 连续，守护交接文档纪律——断档/重复/首节非 1 判 FAIL，反例双阻断实测），docs gate 现为三步命令；四类门禁类别与四 job 结构不变。
>
> **2026-12-02 三续校订**：prototype gate 当日在 anchor_check 之后、zero_drift 之前增第六步 `python product/prototypes/tools/design_audit.py`（设计契约机检，原型设计审计批产物：非空间壳页侧边导航全覆盖防空孤儿页、相关页区块唯一、主操作区 Primary≤1、HTML 标签配平、title／data-page／页头域注记与 manifest 一致；反例三连阻断实测），prototype gate 现为 build→validate→verify_output→anchor_check→design_audit→zero_drift 六步；四类门禁类别与四 job 结构不变。审计结论与修复明细见 `handoffs/原型设计审计-design-audit.md`。

## 1. 任务目标

按 BASE-02 阻塞下的解耦路径，交付 BASE-04 中**不依赖外部实例**的部分：把散在四处的本地门禁固化为一条可复探证据流水线——顺序执行、逐 gate 留证、反例能阻断、无证据不标完成。范围边界：MySQL 真库数据门禁、契约对面流水线、CI 平台与浏览器端到端仍依赖 BASE-02 与 Q-12，不在本批。

## 2. 完成范围

- 新增 `scripts/verify-all.sh`：一键编排四类本地门禁（与 `.github/workflows/ci.yml` 四 job 命令逐条对齐）：
  1. `docs`——`python tools/doclint/delivery_gate.py`；
  2. `prototype`——`build.py`＋`verify_output.py`＋**零漂移指纹复核**（连续两次全量重建 Python sha256 比对）；
  3. `frontend`——`npm ci --no-audit --no-fund && npm run verify`（typecheck＋vitest＋build）；
  4. `backend`——`./mvnw clean verify --no-transfer-progress`（JDK 25 经 dev-env.sh 解析）。
- 证据落盘 `.evidence/run-<UTC戳>/`：每 gate 完整日志＋退出码、`summary.md`（含判定/起止时间/提交 SHA/逐 gate 结果表/边界声明）、`summary.json`（机读）；`.evidence/` 已加入 `.gitignore`。
- 阻断语义：任一 gate 失败立即停止后续 gate，退出码 1，FAIL 证据照样落盘（不静默、不续跑）。
- 文档同步：`README.md` 验证节补流水线入口与边界；`docs/02_方案文档/实施计划-v1.md` BASE-04 状态行改「进行中（部分交付）」＋2026-12-02 复核记录（三件任务表计数未动）。

## 3. 关键改动与决策

1. **命令与 CI 四 job 逐条对齐**：不发明第二套口径——CI job 是权威门禁定义，本地流水线是其可复探副本；CI 平台裁定（Q-12）后同一 commands 可直接搬入流水线定义。
2. **零漂移指纹并入 prototype gate**：把此前临时执行的「两次重建指纹比对」固化为门禁步骤（本机 `find -exec`/`xargs` 报 environment too large，一律 Python hashlib）。
3. **反例阻断实测**（验收核心）：临时删除 `docs/01_需求文档/需求文档-v1.md` 的 FR-M29 行→docs 门禁 FAIL→流水线退出码 1 且 `.evidence/run-20261201T182039Z/` FAIL 证据落盘→`git checkout` 恢复后复跑全 PASS。反例与正例证据目录均留存于本机 `.evidence/`（ gitignore，不占库）。
4. **工具链经 dev-env.sh 单一入口**：JDK 25/Maven/临时目录解析复用既有隔离环境，缺失即失败，不回落系统默认——与临时目录硬约束一致。
5. **不新增公共契约/抽象**：纯 bash 编排＋Python 标准库，无新依赖、无配置文件、无新工具模块。

## 4. 验证方式及结果

| 验证 | 命令／操作 | 结果 |
|---|---|---|
| 语法 | `bash -n scripts/verify-all.sh` | 通过 |
| 首轮全量 | `bash scripts/verify-all.sh` | 四 gate PASS（docs 0s／prototype 1s／frontend 17s／backend 93s），证据 `run-20261201T181729Z` |
| 反例阻断 | 删 FR-M29 行后重跑 | docs FAIL（requirement counts mismatch FR:28）→流水线阻断、退出码 1、FAIL 证据 `run-20261201T182039Z`；恢复后 git status 干净 |
| 终轮全量（summary 格式修正后） | `bash scripts/verify-all.sh` | 四 gate PASS，证据 `run-20261201T182106Z`（summary.md 结果列显示 PASS） |
| 门禁期望未动 | delivery_gate 解析 | PASS docs=3 FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6 |

## 5. 已知限制或风险

- **仅覆盖本地四门禁＋原型零漂移**：MySQL 真库数据验收、契约对面（需前后端双边切片）、CI 平台（Q-12 未裁，Gitee 远端不触发 GitHub Actions）、浏览器端到端均未覆盖——BASE-04 不得据此标完整完成。
- 流水线为 bash 单实现；Windows PowerShell 平行入口（dev-env.ps1 已有）未做，随 CI 平台裁定或按需补。
- `.evidence/` 为机器本地证据（gitignore），换机复探需重跑流水线（这正是「可复探」的设计：命令固定、产物可再生产）。
- backend gate 依赖本机 `.tmp/toolchain/` 隔离 JDK 25；新机器首次需按 BASE-03 文档准备工具链。

## 6. 未完成事项

- BASE-04 完整验收：MySQL 真库门禁、契约测试流水线、CI 平台接入（Q-12）、浏览器端到端证据——均待 BASE-02。
- 业务侧：BASE-02 外部依赖 8 项申请单落实（`handoffs/BASE-02-外部依赖申请清单.md`）。

## 7. 后续接手所需上下文

- 入口：`bash scripts/verify-all.sh`；证据在 `.evidence/run-<UTC>/`（summary.md 人读／summary.json 机读）。
- 门禁权威定义＝`.github/workflows/ci.yml` 四 job；本地流水线命令与其一致，改口径须同改两处。
- BASE-04 在实施计划中的状态已改为「进行中（部分交付）」，完整就绪以 MySQL 真库／契约／CI／浏览器四项补齐为准。
- 三件套与原型口径层工作已收口（REP-24＋REP-97，121/121 锚点）；工程侧当前唯一主线阻塞＝BASE-02 外部资源。