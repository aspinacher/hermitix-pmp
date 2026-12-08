# 治理批-开放集成域JPA持久化投影

## 1. 交付

- OpenIntegrationEntities 双聚合＋OpenIntegrationJpaAdapter（4 端口，open=jpa 开关）；
- controller ObjectProvider 装配（fallback memory）；
- OpenIntegrationJpaAdapterIT H2 往返（Key 生命周期＋投递落库回读；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 9 域——FR-M05 全链双模式可选。

## 3. 踩坑

- 同款模式第三例复用（QA-33/34 两例先行）——零新增坑（模式成熟度判据：第三例起零返工）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

