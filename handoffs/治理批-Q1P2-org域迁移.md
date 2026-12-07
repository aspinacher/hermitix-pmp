# 治理批-Q1P2-org域迁移

## 1. 交付

- app infra：OrganizationEntities（三表；members 联合主键串）＋OrganizationJpaAdapter（hermitix.persistence.org=jpa 开关）；
- OrgController：ObjectProvider 注入（jpa/内存双模式；jpa 判定先行再 seed memory——Q1-P1 模式复用）；
- OrganizationJpaAdapterIT：装配＋H2 往返（createProject→addMember→读回）。

## 2. 踩坑

- MemberRolePort 双方法非函数式接口不能 lambda（第二例——判据固化：接口方法数 ≥2 一律匿名类）；
- 构造器 seed 时序：jpa 判定先行，memory 分支才 seed（Q1-P1 模式）。

## 3. 验证证据

- mvnw clean verify PASS；verify-all 19 门禁 rc=0；阶段总结 §20。

## 4. 挂起

- Q1-P3：testing×2 域迁移；
- Q1-P4：mgmt×3＋release 域迁移；
- Q1-P5：auth/access 域迁移（密码哈希与 TOTP 状态最后）；
- Q1-P6：跨控制器数据互通验证。

