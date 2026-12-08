# 治理批-挡板域JPA持久化投影

## 1. 交付

- StubEntities 双聚合＋StubJpaAdapter（4 端口，stub=jpa 开关）；
- StubController ObjectProvider 装配（fallback memory）；
- StubJpaAdapterIT H2 往返（实例/规则集两次热加载；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 12→11（第 3 例闭合）；FR-M16 双模式可选——规则集原子替换口径延续。

## 3. 踩坑

- 方法名凭记忆猜错——先列领域公开方法（第五例持续应用）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

