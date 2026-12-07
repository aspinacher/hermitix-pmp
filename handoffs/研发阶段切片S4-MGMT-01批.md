# 研发阶段切片S4-MGMT-01批＋规则22补漏

## 1. S4 MGMT-01 需求与设计切片

- 契约源：FR-M06（需求维护/基线/设计评审/定稿快照/差异比较）五反例＋原型 m06-04/06/08。
- 领域层 `RequirementBaselineService`：
  - 需求五态机（TRANSITIONS 单一真源：DRAFT→REVIEWING/REJECTED/ARCHIVED；REVIEWING→BASELINED/REJECTED；BASELINED/ARCHIVED 终态零出边；REJECTED→REVIEWING 重提）；
  - BaselineSnapshot.build 冻结 items＋contentHash（record 不可变＋零写端口＝反例⑤基线快照只读）；
  - ChangeRequest（CR-<baseline>-<seq>＝基线后变更唯一合法入口，反例③留痕）；
  - 设计基线状态机 PENDING→APPROVED/REJECTED（非 PENDING 一律拒；驳回空原因拒，反例④）；
  - 引用登记只增不减（被引用需求禁删的判据来源，反例②；未引用删除＝归档禁物理抹除）。
- API 层 `MgmtController` 六端点：requirements 列表/新建/transitions 流转、baselines 创建（返回冻结 hash）、baselines/{code}/change-requests、design-baselines 提交/reviews 审核；领域 Reason→409 同款消息映射（禁区分存在性）；无会话 401。
- 正反案例 19 新增（core 12＋app 7），**累计 97 全绿**（core 69＋app 24）。

## 2. 规则 22 补漏（协同会话复核揪出）

- 漏报 2 件超限：阶段总结-2026-12-07.md 15,028 B、handoffs/测试域Maven模块化重构方案.md 15,447 B。根因＝上次"全量复扫"只扫 handoffs/README* 系未扫 handoffs 全树（⑥ 口径名不副实，已认账）；
- 拆分：阶段总结切片追加节→`docs/交付成果/阶段总结-研发切片分册-v1.md`（母 15,028→8,071＋分册 7,626）；Maven 方案 §5-§8→`handoffs/测试域Maven模块化重构方案-实施细节分册.md`（母 15,447→10,926＋分册 5,079）；
- 编号修复：拆分致母子节号断档→各自重编号连续（母 1..7、分册 1..4），handoff_numbering 检 121 篇全连续；
- 规则22⑨ 落地：四统计型门禁加「结果集空即 FAIL」断言（delivery_gate/pri_rules/anchor_check/verify_output）；
- 命名教训：分册名「-切片追加-2026-12-07」中文短语＋日期组合被 dgate D3/D4 判 non-chinese/no-suffix→改名「-研发切片分册-v1」纯中文＋-v1。

## 3. 实施期修复

1. MgmtController 误 import org 包 MemberOperationException（编译错，删除）；
2. 测试 fixture 缺闭合**第四次同根复发**（login() setUp 方法体）——纪律升级：**fixture 写完立即编译，禁攒批再编**；
3. dgate D3/D4 对"中文短语+日期"文件名的判定与我以为的例外不同——按门禁实际判据取名。

## 4. 验证证据

- mvnw clean verify：core 69＋app 24＝93（S4 新增 19，累计 97 含 HermitixApplicationTest 等）；
- verify-all 19 门禁 rc=0（含 delivery_gate docs=36 FR=30 tasks=43、handoff_numbering 121 篇、handoff_index check 119=119、anchor_check 非空断言生效、zero_drift）；
- 阶段总结 §10/§11；handoffs 索引 121 篇转正。

## 5. 挂起

- Q1 持久化排期不变（S1-S4 均内存端口）；下一步切片 S5 MGMT-02 变更影响与追溯矩阵（FR-M06 剩余面：变更影响提示/追溯矩阵/缺陷与任务闭环）。

