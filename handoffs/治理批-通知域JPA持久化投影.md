# 治理批-通知域JPA持久化投影

## 1. 交付

- NotificationEntities＋NotificationJpaAdapter（2 端口，notification=jpa 开关）；
- NotificationController ObjectProvider 装配（fallback memory）；
- NotificationJpaAdapterIT H2 往返（落库/已读回读；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 15 域——通知域与 FR-M04★ 同面双模式。

## 3. 踩坑

- 构造器两行引用同字段时逐行替换需整段核验（service 行被误切）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

