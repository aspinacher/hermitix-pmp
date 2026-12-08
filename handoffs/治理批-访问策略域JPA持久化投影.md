# 治理批-访问策略域JPA持久化投影

## 1. 交付

- AccessPolicyEntities 双聚合＋AccessPolicyJpaAdapter（6 端口，policy=jpa 开关）；
- AccessPolicyController ObjectProvider 装配（fallback memory）；
- AccessPolicyJpaAdapterIT H2 往返（Effect 回读/命中留痕/计数；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 13→12（第 2 例闭合）；FR-M29 双模式可选——命中留痕分轨口径在持久化面延续。

## 3. 踩坑

- 方法签名以编译器报错全量核对（define 10 参——先列公开方法判据第四例）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

