# 交接文档：FP 映射登记校验＋规格包线回收（validate.py 入门禁）

## 1. 任务目标

闭合上批自报限制，两条线并行：

1. 「FP→FR 映射仍人工维护」——manifest `fp` 字段旧 FP 码与需求文档 FR 表括注码的映射此前无机器校验，文档改写使码失联会静默发生；
2. `validate.py` 长期红灯——该工具（EXTRA 规格单文件校验器）从未入门禁，且当前实测失败：`spec_f5.py/m17-06-chaos 列数 10 越界(3-9)`。不回收则设计包线（表宽/purpose 长度/池可解析/kind 匹配）持续无机器守护。

## 2. 完成范围

- `anchor_check.py` 增补第 4 类检查 **FP 挂点登记**：自 FR 表第二列括注解析登记码集（斜杠分隔、`B4-B7` 区间展开、`★` 剥离、横切行跳过，得 78 码），manifest `fp` 令牌（剥括注注释、按 `/` 拆分、FR 形式与「—」归口跳过）逐一比对，未登记即失败并给出逐页分布；
- `validate.py` 两处改进入门禁做准备：① 无参运行＝动态发现全部 `spec_f*.py`（不硬编码清单，新增 spec 免改任何入口）；② 路径绝对化（`__file__` 目录锚定，任意 cwd 可跑）；
- **入门禁**：bash／PowerShell／ci.yml 三入口 prototype gate 序列变为 `build → validate → verify_output → anchor_check → zero_drift`（validate 为唯一新增步骤），README 验证块同步；
- 修复 `m17-06-chaos` 列数越线：删除「场景ID」列（10→9），FR-M20 五要素（稳态指标/验证假设/爆炸半径/中止回滚条件/演练记录位）与启用状态/负责人/最近演练全保留，验收语义零损失。

## 3. 关键改动与决策

| 决策点 | 结论 | 理由 |
| --- | --- | --- |
| m17-06 修内容 vs 放松包线 | **修剪列数**，不动 3-9 包线 | 全站点列数分布 5-8 为主、9 一页、10 仅此一页；3-9 是全系统可读性规范，放宽会诱发逐页膨胀 |
| validate 文件清单 | 无参动态 glob，禁硬编码 | 反硬编码纪律；spec_f7 出现时三入口零改动 |
| FP 反向覆盖（每登记码必须有页面） | **不强制**，仅单向「使用的码必须已登记」 | manifest 一页一码天然多对一承载：K1/K4/P1/P2/P3/P5 由同 FR 其他码的页面承载，按码强制覆盖会误报；按 FR 覆盖已由锚点校验 29/29 保证 |
| 共页挂注行 FP | 纳入 FP 登记检查 | 与 FR 检查同口径（note/fp 引用须真实） |
| gate 顺序 | validate 置于 build 后、verify_output 前 | 规格结构（列/字段/purpose）先于产物验收；与零漂移语义不交叉 |

**环境陷阱（重要）**：反例测试 `fp="I1"→fp="Z9"` 为**等长替换**，`git checkout` 恢复与上次编译发生在同一秒，Python pyc 校验用「整秒 mtime＋size」两项——等长同秒下陈旧字节码被判有效，恢复后校验器仍读 Z9。处置：删除 `product/prototypes/tools/__pycache__/manifest*.pyc` 后复跑 PASS。规避手法：git checkout 恢复 manifest.py 后清 pyc，或验货时加 `-B`。此陷阱仅影响 import 型模块（spec 文件走 exec 无此患）。

## 4. 验证方式及结果

- 锚点校验（含 FP 项）PASS：`登记 29 条全部有页面锚点；页面引用 29 条全部已登记；FP 挂点 72 种全部登记于 FR 表括注（登记码 78 种）；EXTRA 键 122==物理页 122；无锚点物理页 0`；
- validate 无参全量：六文件 OK，`合计 122/122 物理页；缺 0`；
- 原型全链路：build 122/122＋verify_output PASS＋零漂移 126 文件 NONE；
- 反例阻断两例：① manifest `m14-02-node-installs` fp 注入未登记码 Z9 → `manifest fp 引用未登记 FP 码 1 种: {'Z9': ['m14-02-node-installs']}` exit 1；② m17-06 修剪前 validate 断言失败（列数 10 越界）即自然反例，修剪后转 PASS；
- 双入口全量四门禁 PASS：bash `run-20261202T011751Z`、PS `run-20261202T011826Z`（末行乱码＝已知捕获层假象）；
- 四 job 命令集与双入口逐条一致复验（prototype 现为 5 条命令，三处同步）；ci.yml 结构复核无 tab、缩进同构；`.ps1` BOM 复验保持。

## 5. 已知限制或风险

- FP 按码覆盖不可机检（多对一承载粒度），按 FR 覆盖由锚点校验保证；若未来 manifest 改一页多码需重估；
- pyc 等长同秒陷阱为环境级窄缺陷，已记录规避手法；未在工具内强制 `-B`（避免掩盖正常缓存收益）；
- validate 的 kind/cols/fields/purpose/n 边界值为设计常量（3-9/2-12/≤120/3-24），本身无机器校验来源，属设计规范转录——后续若 design-style.md 结构化可再收敛；
- ci.yml 仍受本机无 pyyaml 限制仅结构复核。

## 6. 未完成事项

- 本任务范围内无未完成项。
- 全局未决不变：Q-07/Q-10/Q-13/Q-14 收敛待用户拍板；BASE-02 外部依赖待甲方指派。

## 7. 后续接手所需上下文

- prototype gate 现行序列：`build → validate（无参）→ verify_output → anchor_check → zero_drift`；三入口与 README 已同步。
- FP 登记码动态自 FR 表括注解析，**需求文档若改写 FR 第二列括注（增删 FP 码），本检查自动跟随**；新增 FR 横切行无旧码自动跳过。
- 反例手法备忘：FP 反例选**不等长**替换（如 `fp="I1"`→`fp="Z99"`）可避开 pyc 同秒等长陷阱，或反例后直接删 pyc。
- 基线以 `git log`/`git status` 实测为准。