# 治理批-协作域JPA持久化投影

## 1. 交付

- CollaborationEntities 六聚合＋CollaborationJpaAdapter（15 端口全覆盖，collab=jpa 开关）；
- controller ObjectProvider 装配（fallback memory）；
- CollaborationJpaAdapterIT 六聚合 H2 往返（mvnw verify 含 IT PASS）。

## 2. 架构口径

- Q1 持久化收官后的新细项纳入同一开关体系——协作域升级为双模式可选（与 7 域同款开关形状）。

## 3. 踩坑

- 参数名禁与字段同名（cards 遮蔽）；
- 新测试先核对领域构造器现状（AuditService 三参）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

