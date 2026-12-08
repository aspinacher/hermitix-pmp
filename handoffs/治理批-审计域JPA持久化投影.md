# 治理批-审计域JPA持久化投影

## 1. 交付

- AuditEntities＋AuditJpaAdapter（3 端口，audit=jpa 开关）；
- 四消费点同源接线（Audit/Collaboration/Ops/ApprovalCenter——ObjectProvider 注入）；
- AuditJpaAdapterIT H2 往返（put/entries/purgeByObject；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 持久化开关体系扩至 13 域；审计跨域共享＝「一域一真源」在横切面的应用。

## 3. 踩坑

- 变量名与参数名冲突（jpaAudit 局部同名——**局部变量名禁与参数名同名**，S78 遮蔽判据变体）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

