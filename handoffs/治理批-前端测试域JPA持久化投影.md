# 治理批-前端测试域JPA持久化投影

## 1. 交付

- UiTestEntities 三聚合＋UiTestJpaAdapter（7 端口，uitest=jpa 开关）；
- UiTestController ObjectProvider 装配（fallback memory）；
- UiTestJpaAdapterIT H2 往返（版本/运行/基线；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 6→5（第 9 例闭合）；FR-M22 双模式可选——版本链 latestVersion 全扫求最大。

## 3. 踩坑

- saveUiCase/runUi 方法名（先列公开方法判据第八例持续应用）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

