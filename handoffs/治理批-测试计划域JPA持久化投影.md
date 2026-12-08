# 治理批-测试计划域JPA持久化投影

## 1. 交付

- TestPlanEntities 双聚合＋TestPlanJpaAdapter（5 端口，testplan=jpa 开关）；
- TestPlanController ObjectProvider 装配（fallback memory）；
- TestPlanJpaAdapterIT H2 往返（创建→ACTIVE→挂接→执行→CSV 反序列化；mvnw verify 含 IT PASS）。

## 2. 修出真实缺陷（第六个）

- csvToSet 空串守卫缺失——空 caseCodes join 出 "" 反序列化成含空串元素（Set 多一个 ""）——IT 首轮即拦截。

## 3. 踩坑

- 方法名凭记忆猜错（先列公开方法判据持续应用）；执行需 ACTIVE 态（PLAN_NOT_ACTIVATED 领域闸门）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

