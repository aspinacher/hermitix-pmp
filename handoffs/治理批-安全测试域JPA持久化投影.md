# 治理批-安全测试域JPA持久化投影

## 1. 交付

- SecurityTestEntities 三聚合＋SecurityTestJpaAdapter（8 端口，sectest=jpa 开关）；
- SecurityTestController ObjectProvider 装配（fallback memory）；
- SecurityTestJpaAdapterIT H2 往返（版本/运行/证据；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 5→4（第 10 例闭合）；FR-M23 双模式可选——证据链按 runId 派生查询。

## 3. 踩坑

- 先列公开方法判据先行动（本批零猜错）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

