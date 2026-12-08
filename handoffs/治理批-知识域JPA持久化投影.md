# 治理批-知识域JPA持久化投影

## 1. 交付

- KnowledgeEntities 四聚合＋KnowledgeJpaAdapter（8 端口，knowledge=jpa 开关）；
- controller ObjectProvider 装配（fallback memory）；
- KnowledgeJpaAdapterIT H2 往返（四聚合 round-trip；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 11 域。

## 3. 踩坑

- 方法名凭记忆猜错——IT 调用前先列领域公开方法（判据「先核接口全方法」的方法版）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

