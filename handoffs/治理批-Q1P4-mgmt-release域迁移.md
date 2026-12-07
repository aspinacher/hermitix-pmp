# 治理批-Q1P4-mgmt+release域迁移

## 1. 交付

- RequirementBaselineEntities 四表＋RequirementBaselineJpaAdapter（hermitix.persistence.requirement=jpa）；
- ReviewReleaseEntities 七表＋ReviewJpaAdapter（ReviewPort＋CommentPort 双端口，hermitix.persistence.review=jpa）＋ReleaseJpaAdapter（检查单/验收单行存储，hermitix.persistence.release=jpa）；
- MgmtController/ReviewController/ReleaseController ObjectProvider 注入（三开关独立）；
- MgmtReleaseJpaAdapterIT 三域验证（基线 csv 往返／驳回链路／放行冻结）。

## 2. 踩坑

- 泛型 lambda 类型推断失败（AcceptanceEntity 与 ReleaseService.Acceptance 同名歧义）→ 显式 for；
- 跨包 IT 类名须 FQN（ReviewService/ReleaseService 分属 mgmt/release）。

## 3. 验证证据

- mvnw clean verify PASS；verify-all 19 门禁 rc=0；阶段总结 §22。

## 4. 挂起

- Q1-P5：auth/access 域迁移（密码哈希与 TOTP 状态最后）；
- Q1-P6：跨控制器数据互通验证。

