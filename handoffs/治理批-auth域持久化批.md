# 治理批-auth域持久化批

- 日期：2026-12-08（跨零点执行，落档日期以本节为准）
- 类型：治理修正批（auth 域持久化贯通）
- 上游依据：用户目标「按照方案和原型设计重构当前项目……错误的设计或者实现直接重构，正反案例都要验证，持续打磨功能点，禁止使用任何临时的脚本，应该做好规划治理」＋G3 登记的后续批次「后端 auth 域持久化（AuthController 仍私持 InMemoryAuthStores，与 G2 修掉的『访问口读私仓』同类）」。

## 1. 任务目标

让 auth 域的 JPA 适配器不再是死代码：开启 `hermitix.persistence.auth=jpa` 时，用户的用户/会话/风控真正落库（会话跨重启有效），并用正反案例证明。

## 2. 范围

- 在：AuthController 装配改造（双模式生效仓）、AuthJpaAdapter 可见性与事务边界、AuthPersistenceIT 新增 5 例、治理登记。
- 不在：其余域的默认内存模式同源化；前端业务页接线；BASE-02 外部依赖（MySQL 真库）。
- 边界：本批只处理 auth 域持久化这一条链路，不借机扩范围。

## 3. 关键改动与决策

1. **死代码定性**：`AuthJpaAdapter` 实现完备（用户/会话/风控三端口＋幂等种子＋过期清理），但 `AuthController` 永远自建 `InMemoryAuthStores`——开启 jpa 开关也不装配它，适配器从未被使用。这是 G2 根治的「访问口读私仓」同类问题的最后一处残留。
2. **装配口径**：注入 `ObjectProvider<AuthJpaAdapter>`，开启时消费生效持久化仓，缺省仍走内存仓（与其余各域同口径的 `getIfAvailable()` 范式，双模式可选、接口不变）。用户/风控端口由适配器直接实现；会话端口是适配器内聚类 `Sessions`（find 签名与用户端口冲突，故内聚隔离）。
3. **种子幂等**：jpa 模式经适配器 `seedUser` 写入（其内含幂等判断，禁绕过——直写仓会覆盖存量口令哈希）；内存模式维持原「有同名即跳过」。
4. **事务边界**：`AuthJpaAdapter` 补 `@Transactional`——会话撤销（deleteById）与过期清理（派生删除）无自带事务，缺事务则 remove 不可靠（与上一批其余域适配器同口径）。
5. **可见性**：`AuthJpaAdapter` 提为 public（跨包装配需要）。

## 4. 验证方式及结果

- `mvn clean verify`：BUILD SUCCESS。
- 新增 `AuthPersistenceIT`（5 例）：登录会话落库可回读／种子落库且二次种子不覆盖存量口令哈希／登出撤销落库／登录失败风控落库（append-only）／会话自检走持久化仓。
- **IT 守恒门禁自动反映新增**：31 源 == 31 报告 == 43 用例（守恒门禁自身也证明其对新 IT 有效）。
- `scripts/verify-all.ps1`：**五类 gate rc=0**，证据 `.evidence/run-20261209T002710Z/`。

## 5. 已知限制或风险

- 真库验收仍未做（生产目标 MySQL 8 属 BASE-02 未就绪）；本批 IT 跑在 H2 内存库。
- jpa 模式下会话跨**进程**重启是否保留，取决于 `spring.datasource.url` 指向的文件库（部署链路注入 HERMITIX_DB_PATH）——本 IT 只证明「落库且可回读」，跨进程重启未验。
- 其余 30 个域的默认内存模式跨控制器同源化仍未做（后续批次）。

## 6. 未完成事项

1. 前端业务页 1/122→按域逐条垂直切片接线。
2. 其余域默认内存模式的跨控制器同源化＋空态 409 误用在其余 15 处列表 API 的统一清理。
3. auth 域跨进程重启的会话保留真实验证（依赖 BASE-02 文件库注入）。

## 7. 后续接手

1. 首动作：`git status`＋`powershell -NoProfile -ExecutionPolicy Bypass -File scripts\\verify-all.ps1` 实测当前态。
2. 接手叙事从本篇与 `docs/交付成果/阶段总结-前端认证切片-v1.md` §105 起读。
3. 下一批切片口径见 `docs/方案文档/研发阶段重构规划-v1.md` 的 G4 行。
4. 跑单个 IT 的正确姿势：`mvnw -pl hermitix-app -am verify '-Dit.test=类名' '-Dfailsafe.failIfNoSpecifiedTests=false'`（IT 归 failsafe；Maven 属性参数在 PowerShell 下须加引号，否则点号被当参数分隔）。
