# 治理批-Q1P3-testing域迁移

## 1. 交付

- app infra：TestingEntities（四表）＋TestingJpaAdapter（**三端口合一**：CaseService.Repository＋CaseReviewService.ReviewPort＋CaseStatusPort——同存储消除评审与用例库数据不同步隐患）；
- CaseController：ObjectProvider 注入（hermitix.persistence.testing=jpa 开关）；
- TestingJpaAdapterIT：版本链 append-only 落库＋ReviewPort 复用验证。

## 2. 架构发现

- 内存模式下 CaseService 与 CaseReviewService 两套 Map 本就不同步（跨控制器不通的三度佐证之一）；
- jpa 模式单适配器三端口＝天然一致——**反向证明 Q1 连片的正确性**。

## 3. 踩坑

1. steps CSV 序列化分隔符清洗（action/expected 含 | 与 ; 的替换）；
2. CaseReviewService 构造需 CaseStatusPort——适配器补第三接口（findCase/putCase 同名复用）；
3. IT 断言笔误（执行前应为 0 条）。

## 4. 验证证据

- mvnw clean verify PASS；verify-all 19 门禁 rc=0；阶段总结 §21。

## 5. 挂起

- Q1-P4：mgmt×3＋release 域迁移；
- Q1-P5：auth/access 域迁移（最后）；
- Q1-P6：跨控制器数据互通验证。

