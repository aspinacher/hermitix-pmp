# 治理批-运维域JPA持久化投影

## 1. 交付

- OpsEntities 三聚合＋OpsJpaAdapter（6 端口，ops=jpa 开关）；
- OpsController ObjectProvider 装配（审计＋运维双 fallback）；
- OpsJpaAdapterIT H2 往返（三聚合 round-trip；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 14 域——FR-M17 双模式可选。

## 3. 踩坑

- 方法名凭记忆猜错——先列领域公开方法（第三例持续应用）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

