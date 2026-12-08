# 治理批-精准测试域JPA持久化投影

## 1. 交付

- PrecisionEntities＋PrecisionJpaAdapter（3 端口，precision=jpa 开关）；
- PrecisionController ObjectProvider 装配（fallback memory）；
- PrecisionJpaAdapterIT H2 往返（生成/采纳）＋csvToSet 空串守卫回归测试（QA-45 判据复用；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 3→2（第 12 例闭合）；FR-M24 双模式可选——状态机序列化回读。

## 3. 踩坑

- generate 需 5 参（末位 BooleanSupplier 变更检测器——签名以编译器报错全量核对，第五例）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

