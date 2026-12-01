# 交接文档：FR-M29 访问策略与违例留痕落地＋FP 待挂缺口闭包

- 批次提交：`3a2698a`（m05-01/02 归口 FR-M05＋design-index 动态计数）、`957e657`（FR-M29 落地，FP 缺口归零）；均已推送 Gitee `rewrite/from-scratch` 并经 `git ls-remote` 核实（957e657b0408e3197b7c3ec43bcd9c6f699a0835）。

## 1. 任务目标

闭包门户最后一项登记在案的遗留待办——manifest 四处「FP 待挂」页面（m02-04/05、m05-01/02）的 FP→FR 映射归属，使门户与 design-index 的「FP 待挂」缺口归零，且全部 29 条 FR 有页面承载。

## 2. 完成范围

- m05-01「API 客户端」／m05-02「Webhook 订阅」：fp 由「待挂 FP」改锚 `B8/L5`（FR-M05 正文明文列举，事实性漏挂直修）。
- m02-04「策略配置」／m02-05「违例留痕」：经用户裁定方案乙，新增 **FR-M29 访问策略与违例留痕**（FR 28→29），两页 fp 改锚 `FR-M29（横切新增）`；FR-M02 标题去「策略」。
- 三件套 v1.4：需求文档（FR-M29＋FR-M02 改名＋§11 裁定记录）；解决方案（平台底座行纳入访问策略）；实施计划（CORE-06 切片，任务 41→42＋§9 变更行）。
- 门禁期望值 FR=29、tasks=42；render.py `design_index_md` 头部硬计数（125 行/120 物理页/三数持账/78FP/4 页待挂）改为按 manifest 实算，末行 authority 由废弃的 `docs/03_领域设计/` 旧路径改指现行三件套。
- requirements-summary.md §6、management-portal-design.md §10（遗留清零）、page-layout-spec.md 状态行同步裁定闭环。

## 3. 关键改动与决策

- **用户裁定（AskUserQuestion，方案乙）**：m02-04/05 另立 FR-M29，而非扩写 FR-M02 或删页；前置分析四案评分（甲 8.8／乙 7.0／丙 5.6／丁淘汰）已呈报后裁诀。
- FR-M29 口径：策略档 CRUD（时间窗口/IP 段/频次限制/角色排除，效果含允许/拒绝/二次认证）＋受保护请求按策略判定＋命中记录按权限查询导出；验收明确**与审计日志分轨不混写**（FR-M03 B9 边界不被破坏）。
- FR-M02 标题「权限与策略」→「权限」：策略治理归 FR-M29，消除名实不符。
- m05-01/02 属**事实性修复**：FR-M05 正文明文「在 P2 提供经批准的 API Key、Webhook…」，无设计裁量空间，按「明确问题直修」惯例执行。
- 设计输入文档保持「历史实测不改写、勘误体追加」修订纪律。

## 4. 验证方式及结果

- `python product/prototypes/tools/build.py` → PASS：manifest 126 行＝121 物理页＋5 共页，121/121。
- `python product/prototypes/tools/verify_output.py` → PASS：pages/ 121/121、死链 0、外网依赖 0、pages-index 121 条、design-index 126 行。
- `python tools/doclint/delivery_gate.py` → PASS：`docs=3 FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6`。
- 二次重建零漂移（Python sha256 全量指纹）；design-index 头部自动转为「FP 勾稽：全部物理页均有 FP 锚点或归口登记，无待挂缺口」。
- 旧计数残留扫描（28 条/41 个/tasks=41/FR=28）为 0；Gitee 远端核实一致。

## 5. 已知限制或风险

- FR-M29 仅落到需求/方案/计划/原型锚点层，实现未开工（策略判定与留痕属 CORE-06，P1，依赖 BASE-02 环境）。
- 策略与审计的「分轨」边界目前仅停留在验收条款层面，切片设计时需给出表结构分轨落点。
- m05 两页为 P2 条件范围（FR-M05 不占默认 MVP），原型保留仅作交互参考。

## 6. 未完成事项

- BASE-02 外部依赖阻塞未解：外部 IdP、MySQL、Kafka、依赖／制品仓、负责人缺（申请清单见 `handoffs/BASE-02-外部依赖申请清单.md`）；BASE-04、AUTH-01、DATA-01 依赖之。
- 历史遗留：页面级原型补绘事项（首批 24 代表页深化口径待定）。

## 7. 后续接手所需上下文

- 权威现状：`docs/` 三件套 v1.4；29 条 FR＝FR-M01～M29（M24/M27/M28/M29 为横切新增）；42 个最小交付任务（含 CORE-06）。
- 门禁期望值 FR=29、tasks=41→42 已改；任何 FR/任务增减须同步 `tools/doclint/delivery_gate.py` 与 page-layout-spec.md 状态行。
- manifest fp 口径：旧 FP 锚点（B/L/H…）＋「—（聚合/衍生/壳件）」＋横切新增直写 FR 编号三种形态并存；「待挂 FP」现已清零，新增页面不得再留待挂。
- 协作规则不变：新需求先登记待办；「如何处理」类先出方案评分；完成声明附命令与真实输出；Gitee token 推送后 `git ls-remote` 核实。