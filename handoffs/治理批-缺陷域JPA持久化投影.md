# 治理批-缺陷域JPA持久化投影

## 1. 交付

- DefectEntities 双聚合＋DefectJpaAdapter（5 端口，defect=jpa 开关）；
- 双消费者同源接线（Automation＋OpenIntegration——ObjectProvider 注入）；
- DefectJpaAdapterIT H2 往返（fromCase 来源锚定/证据/CSV 空集守卫；mvnw verify 含 IT PASS）。

## 2. 里程碑

- **持久化扩展路线图 14/14 全闭合**——30 个有状态领域服务全部具备 JPA 投影（双模式可选全覆盖）。

## 3. 踩坑

- 双消费者接线时构造器局部变量与字段重名（遮蔽判据再应用）；
- OpenIntegrationService 构造参数位错插（sink lambda 位置先核构造器签名）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

