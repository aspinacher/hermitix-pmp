# 治理批-制品域JPA持久化投影

## 1. 交付

- ArtifactEntities 三聚合（含 @Lob 内容独立表）＋ArtifactJpaAdapter（7 端口，artifact=jpa 开关）；
- ArtifactController ObjectProvider 装配（fallback memory）；
- ArtifactJpaAdapterIT H2 往返（登记/内容 LOB/令牌；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 11→10（第 4 例闭合）；FR-M14 双模式可选——元数据/内容分离（@Lob 独立表）。

## 3. 踩坑

- upload type 参数是 String 非枚举；checksum 需 SHA-256 自算（先列公开方法判据第六例）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

