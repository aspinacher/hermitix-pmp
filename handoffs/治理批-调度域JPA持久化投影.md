# 治理批-调度域JPA持久化投影

## 1. 交付

- SchedulerEntities 五聚合＋SchedulerJpaAdapter（9 端口，scheduler=jpa 开关）；
- SchedulerController ObjectProvider 装配（fallback memory）；
- SchedulerJpaAdapterIT H2 往返（五面 round-trip；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 8→7（第 7 例闭合）；FR-M15 双模式可选——jpa 模式待办空集合法（种子语义：内存预置，jpa 真实写入）。

## 3. 踩坑

- jpa 模式待办空集合法（种子语义分域：内存预置演示数据，jpa 真实写入——**种子策略按模式分域声明**）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

