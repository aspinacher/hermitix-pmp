# 交接文档：管理端扩展批次（FR-M27／FR-M28 落地）

- 批次提交：`1906596`（119 页批：FR-M24 建页＋三处内容同步＋两份设计文档）、`5fdefcf`（管理端设计文档）、`145ac36`（FR-M27／FR-M28 文档与原型落地）；均已推送 Gitee `rewrite/from-scratch` 并经 `git ls-remote` 核实远端一致（145ac3661f7596aec8fc27b84badb4fc64f7d1b9）。

## 1. 任务目标

将管理场景纳入平台设计边界：为管理人员提供与执行层相区隔且可协同的管理端设计（功能需求、数据视图、权限控制、操作流程），并按用户裁定以新增 FR 独立承载的方式把「项目组合总览」「我的审批」纳入需求、方案、实施计划与原型全链落地。

## 2. 完成范围

- 设计文档：新增 `product/design-docs/management-portal-design.md`（v1.1 已裁定口径）与 `test-domain-layering-persona.md`（分层与人群差异化设计）。
- 需求文档 v1.3：新增 FR-M27、FR-M28（横切新增，无旧 FP 挂点）；§11 补管理端扩展裁定记录。
- 解决方案 v1.3：§3 管理轮行改「M06–M08、M26–M28」并注明只读投影承载；§3.5 增两份设计文档引用。
- 实施计划 v1.3：阶段 2 增 MGMT-08、MGMT-09 两条最小交付任务；QA-03 补 m01-19 工作台计划口径汇总区块。
- 原型 119→121 页：新增 m01-20-portfolio（FR-M27，T4 custom body）、m01-21-approvals（FR-M28，T1 EXTRA）；增强 m01-19 工作台（计划口径汇总，无执行证据置灰）；manifest／build／verify 计数同步；page-layout-spec.md 改 121/121 口径。
- 门禁：`delivery_gate.py` 期望值 FR=28、tasks=41；实测 PASS。

## 3. 关键改动与决策

- FR-M27 项目组合总览：管理轮只读投影（阶段／待审批／开放风险／最近发布），汇总只读不写业务表，逐项目鉴权，无权限项目不出现且不进计数，组合计数与逐项目明细一致。
- FR-M28 我的审批：复用 M06／M26／M07 既有审批点，不新增审批轨；驳回必填意见；审批不替代执行证据、不改写工具轮执行记录（三通道协同：管理轮回答「是否放行」、工具轮回答「做得怎样」）。
- 原型 fail-closed 呈现：m01-20 表内含「PRJ-2026-040 无权限不进计数」反例行；m10-11 无映射数据不生成推荐；m01-19 计划汇总无执行证据置灰（FR-M09）。
- 分层与人群设计纪律落盘：L1 主流程／L2 支撑／L3 专业纵深／L4 条件扩展＋七类人群矩阵＋治理两问；管理端三类人群（平台管理员／PM／客户验收方＋测试经理管理视角）分层映射。
- 用户三次裁诀全部执行：FR-M24 方案 A 建独立页；FR-M20/21/23 立即同步；管理端三项按推荐（B-1 新增 FR、B-2 新增 FR 并建页、测试经理视图增强 m01-19）。

## 4. 验证方式及结果

- `python product/prototypes/tools/build.py` → PASS：「manifest 行数 126（物理页 121＋共页挂注 5）…校验通过：121/121 物理页 EXTRA 全覆盖、links 可解析、试渲染无异常」。
- `python product/prototypes/tools/verify_output.py` → PASS：「pages/ 121/121；死链 0；外网依赖 0；壳要件齐备；pages-index.js 121 条；design-index.md 126 行」。
- 二次重建零漂移：Python 全量 sha256 指纹比对，143 个文件两次重建完全一致（确定性确认；注意本机 `find -exec`／`xargs` 因环境体积限制不可用，须用 Python 复算）。
- `python tools/doclint/delivery_gate.py` → PASS：`docs=3 FR=28 IR=17 NFR=11 Q=15 tasks=41 milestones=6`。
- 推送核实：`git ls-remote origin rewrite/from-scratch` 与本地 HEAD 同为 `145ac36`。

## 5. 已知限制或风险

- 管理端两通道仅有原型交互参考，后端实现未开工（依赖 BASE-02 外部环境；MGMT-08 等任务 P1）。
- 审批复用 M06／M26／M07 审批点的实现细节（审批单模型、跨域待办聚合）待切片设计时细化。
- Gitee 下 GitHub Actions 不触发，CI 四类 job 未实际执行；BASE-04 完整证据流水线未开始。
- 门户「FP 待挂」标记仍存在于 m02-04／m02-05（见遗留）。

## 6. 未完成事项

- m02-04／m02-05「策略配置／违例留痕」fp＝「待挂 FP」的 FP→FR 映射归属确认（建议归 FR-M02 的 B3 验收条款或另立 IR），以关闭门户「FP 待挂」标记。
- BASE-02 外部依赖阻塞未解：外部 IdP、MySQL、Kafka、依赖／制品仓、负责人缺；BASE-04 依赖 BASE-02 未开始。
- 历史遗留：页面级原型补绘等早期事项未收尾。

## 7. 后续接手所需上下文

- 权威现状：`docs/` 三件套 v1.3 为唯一现行规格；旧六册在 `backup/docs-legacy-20261130/` 禁引为现行规格。
- 勿提交物：`tools/requirements/`、`product/design-docs/requirements-traceability{,-report}.json` 为未提交旧基线产物，不属于现行门禁。
- 命令入口：门禁 `python tools/doclint/delivery_gate.py`；原型 `python product/prototypes/tools/build.py`＋`verify_output.py`；原型单一真源＝`manifest.py`（126 行＝121 物理页＋5 共页挂注），任何页数变动须同步 build／verify 期望值与 page-layout-spec.md。
- 临时文件统一落仓库 `.tmp/`；`.workbuddy/` 与 `.task-memory/` 均 git 忽略，恢复会话先读 `.workbuddy/memory/` 最新日志。
- 协作规则：新需求先登记待办（目标/范围/约束/验收）后实现；「如何处理」类问题先列方案评分再等裁定；完成声明附命令、真实输出、测试 ID、指纹与未验项。