# 治理批-风险域JPA持久化投影

## 1. 交付

- RiskEntities 双聚合＋RiskJpaAdapter（5 端口，risk=jpa 开关）；
- controller ObjectProvider 装配（fallback memory）；
- RiskJpaAdapterIT H2 往返（全链＋归档标记；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 10 域——风险域与组合总览计数端口同源。

## 3. 踩坑

- 匿名实现前先核接口全方法（IncidentPort 双方法）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

