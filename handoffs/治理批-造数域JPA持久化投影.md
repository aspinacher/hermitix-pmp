# 治理批-造数域JPA持久化投影

## 1. 交付

- DataFactoryEntities 四聚合＋DataFactoryJpaAdapter（9 端口，datafactory=jpa 开关）；
- DataFactoryController ObjectProvider 装配（fallback memory）；
- DataFactoryJpaAdapterIT H2 往返（四聚合 round-trip；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 9→8（第 6 例闭合）；FR-M12 双模式可选——池条目复合键序列化。

## 3. 踩坑

- claim 三参＋generateData 方法名（先列公开方法判据持续应用）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

