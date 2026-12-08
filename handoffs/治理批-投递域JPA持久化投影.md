# 治理批-投递域JPA持久化投影

## 1. 交付

- DeliveryEntities 双聚合＋DeliveryJpaAdapter（4 端口，delivery=jpa 开关）；
- controller ObjectProvider 装配（fallback memory）；
- DeliveryJpaAdapterIT H2 往返（mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 12 域——FR-M04★ 双模式可选；subscribed 从布尔真值升级为订阅表数据行。

## 3. 踩坑

- 同款模式第六例复用——零新增坑（模式成熟度：六例起零返工）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

