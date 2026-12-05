# 交接文档：FR 锚点完整性校验器（anchor_check.py）接入证据流水线

## 1. 任务目标

把 REP-24（24 代表页）与 REP-97（91 非代表页）两批**人工**锚点收口结论升级为**机器门禁**，堵三类此前无机器守护的漂移：

- 删页遗留死配置（孤儿 EXTRA 键／孤儿 custom body）——m17-08-diag-cases 即该类缺陷，上批靠人工盘点才发现；
- 原型锚点引用未登记 FR（文档重排后页面仍引旧号）；
- 需求文档登记 FR 无任何页面锚点（新增需求漏建承载页）；
- 物理页零锚点（REP-97「121/121 有锚点」收口线无机器等价物）。

## 2. 完成范围

- 新增 `product/prototypes/tools/anchor_check.py`（无第三方依赖，cwd 无关，`__file__` 结构锚定仓库根，与 zero_drift.py 同一手法）；
- 接入三处入口，prototype gate 命令序列变为 build → verify_output → **anchor_check** → zero_drift：
  - `scripts/verify-all.sh`（gate_prototype）；
  - `scripts/verify-all.ps1`（Invoke-Gate 'prototype'，BOM 已复验保持）；
  - `.github/workflows/ci.yml`（prototype job 新增步骤「FR 锚点完整性校验」）；
- README 验证代码块补该命令；
- 修复校验器首跑捕获的真实缺口：`m10-09-specs-overview`（规格总览，聚合 G2/G3/G4）无 banner 且 fp 为「—（G2/G3/G4 聚合）」，REP-97 人工审计漏补——按该批纪律新增 banner：`三类规格共用同一登记口径：规格版本可反查、执行记录自持且结果与证据可追溯（FR-M21/FR-M22/FR-M23）`（`spec_f3.py`）。

## 3. 关键改动与决策

| 决策点 | 结论 | 理由 |
| --- | --- | --- |
| 判据来源 | 登记表自 `docs/01_需求文档/需求文档-v1.md` FR 表行（`^\|\s*FR-M(\d+)\s*\|`）解析；页数自 manifest 实算 | 反硬编码纪律：文档增删 FR、增删页均自动跟随，无期望值可漂 |
| 锚点来源 | 每页＝EXTRA 全部嵌套字符串值＋manifest note/fp＋custom body 文本 | 覆盖 REP 两批实际落点（banner/purpose/fields/cols/actions/filters/links/stats/empty/body） |
| 链式写法 | `FR-M21/FR-M22/FR-M23` 展开为三条；`FR-M09（G6★` 正常截取 | 锚点源实际存在两种写法；编号统一补零两位归一 |
| 共页挂注行 | note/fp 引用纳入「登记」检查，**不**纳入覆盖/无锚点检查 | 共页非物理页，不承载页面；但其引用仍须是真实 FR |
| FP 双轨 | fp 非空且非「—」开头即视为有挂点（REP-97 收口线基准） | 旧 FP 码与 FR-M2x 横切新增双轨可溯（manifest docstring 口径） |
| 孤儿键检查 | 独立成项，不依赖 build.py | build.py 只强制「物理页⊆EXTRA」单向；反向孤儿键正是 m17-08 逃逸路径 |
| gate 顺序 | anchor_check 置于 verify_output 之后、zero_drift 之前 | 先验收产物、再验口径一致性、最后指纹比对；与零漂移语义（两次重建一致）不交叉 |

## 4. 验证方式及结果

- 校验器正跑：`FR 锚点校验 PASS：登记 29 条全部有页面锚点；页面引用 29 条全部已登记；EXTRA 键 122 == 物理页 122（孤儿键 0）；custom body 全部归属物理页；无锚点物理页 0。`
- 原型三门：build 122/122 PASS＋verify_output PASS（死链 0/外网 0/壳要件齐备/pages-index 122/design-index 127 行）＋零漂移 126 文件 NONE。
- **反例阻断（两种，均 exit 1，git checkout 恢复后复跑 PASS）**：
  1. 临时将 m01-08 banner `FR-M08` 改为 `FR-M99` → `锚点引用未登记 FR 1 条: ['FR-M99']`（含逐页分布）；
  2. 临时向 spec_f1 EXTRA 注入孤儿键 `m99-99-ghost` → `EXTRA 孤儿键 1（不在 manifest 物理页）`。
- 全量证据流水线双入口（含新校验步骤）：
  - bash `run-20261202T005716Z`：docs/prototype/frontend/backend 四门禁全 PASS（exit 0）；
  - PowerShell `run-20261202T005805Z`：四门禁全 PASS（exit 0；末行乱码＝PS 5.1 重定向捕获层已知假象，证据文件 UTF-8 正常）。
- 四 job／双入口命令集逐条一致复验：docs 1 条＋prototype 4 条＋frontend/backend 各 2 条，anchor_check 为唯一新增命令，三处同步无遗漏。
- ci.yml 结构复核（本机无 pyyaml）：无 tab、缩进与既有步骤同构（6 空格 step／8 空格 run）。
- `.evidence/` git 忽略确认（不入库）；`.ps1` BOM 复验 `True`。

## 5. 已知限制或风险

- 校验器不支持 FR 编号**区间**写法（如 `FR-M01～M29`）：当前锚点源无此写法（区间仅出现在 spec docstring 与 manifest docstring，非扫描目标）；未来若引入需同步扩展正则。
- FP→FR 映射仍是 manifest `fp` 字段人工维护：横切新增 FR 挂点时须人工更新 fp 注释与 docstring 括注映射，本校验器只查「FR 文本引用」与「fp 是否非空挂点」，不反查 FP 码合法性。
- 「无锚点页 0」的判定基准＝有 FR 引用或有 FP 挂点；若未来删除某域全部 FR 引用且 fp 置「—」，该页会被判失败——这是预期行为（REP-97 收口线的机器化）。
- ci.yml 因本机无 pyyaml 只做了结构复核，未做 YAML 解析机检（沿用上批既定降级策略）。

## 6. 未完成事项

- 本任务范围内无未完成项。
- 全局未决不变：Q-07/Q-10/Q-13/Q-14 收敛待用户拍板（决策包＋执行预检就绪，拍板后按 §6 七条直执）；BASE-02 八项外部依赖待甲方指派；MySQL 真库数据门禁、契约对面、CI 平台、浏览器端到端仍属 BASE-02/Q-12 依赖范围。

## 7. 后续接手所需上下文

- 校验器入口：`python product/prototypes/tools/anchor_check.py`（任意 cwd）；退出码 0/1，失败输出前 40 项明细。
- 新增/删除原型页或 FR 后无需改本校验器任何期望值（自动实算）；但删页后务必跑一次本校验确认孤儿 EXTRA 键为 0（这正是它存在的意义）。
- 反例演习手法：改 spec 文本引旧号/注入孤儿键 → 校验 FAIL → `git checkout -- <spec文件>` 恢复。注意恢复前勿把该 spec 的其他未提交改动一起冲掉（本次反例选在干净文件 spec_f1.py 上做）。
- 证据目录 `.evidence/run-<UTC>/` 不入库；双入口 summary 字段一致。
- 基线：本批提交后以 `git log`/`git status` 实测为准，勿沿用本文数字。