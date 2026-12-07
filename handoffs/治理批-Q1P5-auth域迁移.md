# 治理批-Q1P5-auth域迁移（Q1收官）

## 1. 交付

- AuthEntities 三表（密码哈希/TOTP 密钥按哈希存储，明文禁入库）＋AuthJpaAdapter（UserStore＋RiskStore 双端口＋Sessions 组合类）；
- hermitix.persistence.auth=jpa 开关；种子幂等＋过期会话清理；
- AuthJpaAdapterIT：种子幂等/session 往返（撤销即失效）/风控 append-only。

## 2. 踩坑

- UserStore.find 与 SessionStore.find 同签名不同返回型——单类不能双实现，组合内聚类解决（与 InMemoryAuthStores 同款）；
- anti_hardcode 抓到 IT 硬编码 IP 127.0.0.1——修为 InetAddress.getLoopbackAddress()（禁入规则连自家 IT 都管）。

## 3. 验证证据

- mvnw clean verify PASS；verify-all 19 门禁 rc=0；阶段总结 §23。

## 4. 挂起

- Q1-P6 跨控制器数据互通验证（下轮）；
- access 域（M02 权限目录种子）迁移随 Q1-P6 一并落。

