# 治理批-MemberRolePort角色授权映射接线

## 1. 交付

- core AuthorizationService.MemberWritePort 写端口（addMemberRole/revokeMemberRole）；
- app AccessSeed 实现写端口（幂等＋撤销置 revokedAt）；
- OrgController MemberRolePort 从 no-op 接真实实现（成员加入即授角色/移除即撤销——M02-M01 联动闭合）；
- MemberWritePortTest 写入/幂等/撤销三态验证（347→348）。

## 2. 架构口径

- 写端口补齐＝「只读端口是半个端口」——授权链路（验权）有了，授权链路（写权）补上才算闭环；
- no-op 盘点第二例接真实实现。

## 3. 踩坑

- **对同一文件的多轮字符串替换必须每轮验证前序修改仍在**（core 接口区被覆盖丢失一次，重加）；
- 嵌套类追加切断方法体（S45/S55 教训复用）。

## 4. 验证证据

- mvnw clean verify PASS（348 测试）；verify-all 19 门禁 rc=0。

