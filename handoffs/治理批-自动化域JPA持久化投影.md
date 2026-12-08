# 治理批-自动化域JPA持久化投影

## 1. 交付

- AutomationEntities 三聚合＋AutomationJpaAdapter（8 端口，automation=jpa 开关）；
- AutomationController ObjectProvider 装配（fallback memory）；
- AutomationJpaAdapterIT H2 往返（版本/运行/flaky；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 2→1（第 13 例闭合）；FR-M21 双模式可选——flaky 标记独立表 existsById。

## 3. 踩坑

- run 6 参（无 flakyNote 位）＋markFlaky 是仓方法非服务方法（先列公开方法判据第六例——服务面与仓面边界核对）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

