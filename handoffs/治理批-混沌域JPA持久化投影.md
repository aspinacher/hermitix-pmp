# 治理批-混沌域JPA持久化投影

## 1. 交付

- ChaosEntities 双聚合＋ChaosJpaAdapter（4 端口，chaos=jpa 开关）；
- ChaosController ObjectProvider 装配（fallback memory）；
- ChaosJpaAdapterIT H2 往返（场景/运行；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 4→3（第 11 例闭合）；FR-M20 双模式可选——目标节点 CSV 序列化。

## 3. 踩坑

- createScenario 8 参（faultTemplate 需合法枚举名——签名与枚举全量核对，本批零返工）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

