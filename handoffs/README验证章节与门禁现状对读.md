# README验证章节与门禁现状对读

## 1. 任务目标

承接上一轮提议的下一批可自行完成交付物，对 README「验证」章节及门禁载体（`scripts/verify-all.sh` 头部注释）做一次与四类 gate 真实现状的逐条对读，修掉「文档描述滞后于实际执行序列」的漂移，确保任何人照 README 单跑命令或读脚本头部即可复现完整门禁集。

## 2. 完成范围

- `README.md` 三处修正：
  1. 第 70 行四类门禁括注：docs 括注补「D1 引用存在性」（原只列三项工具，实际 gate_docs 跑四个：delivery_gate→anti_hardcode→handoff_numbering→dgate）；前端／后端括注改为「前端类型测试构建／后端测试构建」与脚本注释同词；
  2. 单跑命令清单补 `python product/prototypes/tools/zero_drift.py`（此前 prose 提到零漂移指纹但命令清单缺该条，照清单单跑复现不了完整六步）；
  3. 命令清单其余 9 条与 `gate_docs`／`gate_prototype` 实际逐条比对一致（无其他缺漏）。
- `scripts/verify-all.sh` 头部注释一处修正：第 4 行原型段由「原型生成＋产后验收＋零漂移指纹」旧三步描述改为六步实况（生成→EXTRA 规格校验→产后验收→FR 锚点→设计契约机检→零漂移指纹），docs 段补「D1 引用存在性」。
- 全仓同型扫描（六步序列／四步门禁表述）：`verify-all.ps1` 第 89 行六步实际执行无过时注释；`.github/workflows/ci.yml` prototype job 六步齐备；其余「五步」字样均位于带「历史记录」限定或日期锚（「当日扩展为…五步」）的历史交接文档与日志，按只追加纪律不追溯改写（现行口径指针已在那些文档内指向 README 验证节）。

## 3. 关键改动与决策

- **只修当前口径载体，不追溯历史文档**：handoffs/ 中 `BASE-04-证据流水线部分交付.md` 等含五步序列的文档均带「本文所列为历史记录，现口径以 README 验证节为准」的显式限定，按本仓「旧文档只追加校订、不追溯改写」惯例不动；逐份补注会造成注记套注记，且指针已能防误读。
- **docs 口径从三项改为四项**：门禁期望值未动（仍 FR=30/NFR=11/Q=15/tasks=43），仅是描述与 gate_docs 实际四工具对齐——dgate（D1 引用存在性）2026-12-02 即已入四入口，README 括注属漏记而非流程变更。
- **零漂移命令入清单**：保持「README 能单跑复现」这一属性完整化；未把 frontend/backend 命令加入单跑清单（README「本地运行」节已有 `npm run verify`／`mvnw clean verify`，此处不重复）。

## 4. 验证方式及结果

- `bash scripts/verify-all.sh` 全量：**全部 gate PASS**（证据 run-20261202T190149Z）——docs 四步 PASS、prototype 六步 PASS（零漂移 126 文件 NONE）、frontend、backend PASS（19.4s）。
- 对读取证：`grep` 逐条比对 README 9+1 条命令 vs `gate_docs`/`gate_prototype` 函数体（scripts/verify-all.sh 37-51 行）；`grep` 确认 ci.yml prototype job 六步（49-59 行）与 ps1 六步（第 89 行）三入口一致。
- 本批改动不含门禁逻辑，改后全量 PASS 证明文档修正未破坏任何执行路径。

## 5. 已知限制或风险

- 历史交接文档中的「五步」字样（含每日日志）仍是字面旧值，新接手者若只读旧交接而不读 README 可能短暂困惑——缓解＝那些文档内已有「以现行文件为准」指针，且 README 为单一当前口径已明示。
- 「docs 三步」字样残留在 `.workbuddy/memory/` 历史日志（append-only 不改）与旧交接中，同样按历史记录处理。
- 本批不改任何门禁期望值、不调序列、不动 ci.yml。

## 6. 未完成事项

- 上一轮提议的另两项：a) 45+ 份交接文档检索索引台账；c) 外部输入观察期催办模板——待用户示下或按批次推进。
- handoff_numbering 检的是文档结构，不检文档内容与真源一致性；此类「描述漂移」仍依赖人工定期对读（本批即一次实例），无机器门禁可完全替代。

## 7. 后续接手所需上下文

- README「验证」节是门禁命令的对外单一口径；`scripts/verify-all.sh`／`.ps1`＋`ci.yml` 三入口是执行单一实现集合；以后新增/删减 gate 步骤时三处＋README 必须同批改（本次即该纪律的一次补漏）。
- 六步现行序列＝build→validate→verify_output→anchor_check→design_audit→zero_drift；docs 四步＝delivery_gate→anti_hardcode→handoff_numbering→dgate。
- 本批提交后，文档与执行三者已对齐；下批若做 a) 索引台账，应以本 README 口径为门禁族索引基准。