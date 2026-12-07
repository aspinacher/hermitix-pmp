# 研发阶段切片S1-AUTH-01批

## 1. 背景与目标

- 用户令（2026-12-07）：「按照方案和原型设计重构当前项目，现在是研发阶段，错误的设计或者实现直接重构，正反案例都要验证，持续打磨功能点，禁止使用任何临时的脚本，应该做好规划治理」。
- 立项产物：`docs/方案文档/研发阶段重构规划-v1.md`（五约束拆解/实现盘点 26 源文件/切片路线 S1–S5+/DoD/反例设计纪律）。

## 2. 本批交付（AUTH-01 登录与认证切片）

### 2.1 领域层（hermitix-core，cn.hermitix.pmp.auth）

| 类 | 职责 | 正反案例测试 |
|---|---|---|
| PasswordHasher | PBKDF2WithHmacSHA256（JDK 内置，210k 轮）＋随机盐＋常量时间比对；fail-closed 解析（禁格式错当匹配） | PasswordHasherTest 7 例 |
| TotpVerifier | RFC 6238 HmacSHA1、30s 步长、±1 窗口、时钟可注入、Base64 密钥 | TotpVerifierTest 7 例 |
| OidcCallbackValidator | state（一次性防重放）→ nonce（防替换）→ RS256 签名（IdP 公钥）→ 账号唯一映射（subject 一对一）四关 fail-closed | OidcCallbackValidatorTest 10 例 |
| AuthenticationService | 登录/登出/会话解析/风控留痕；失败统一消息（禁账号枚举）；未知用户也走哈希（时序侧信道防护） | AuthenticationServiceTest 7 例 |
| InMemoryAuthStores | 端口内存实现（开发态/测试夹具；持久化按 Q1 排期） | — |

### 2.2 API 层（hermitix-app）

AuthController：POST /api/v1/auth/login｜POST /api/v1/auth/logout｜GET /api/v1/auth/session——契约与原型 m01-01/02 对齐；401 统一消息；MockMvc 4 例（含登录→session 200→logout 204→session 401 正反闭环）。

### 2.3 测试与门禁

- `mvnw -o clean verify` BUILD SUCCESS：core 35 测试（31 新增＋4 既有 WorkspaceTemp）＋app 5；
- 切片门禁脚本 `scripts/gates/auth-slice.ps1`（禁临时脚本：随交付入库，后续切片复制改名）；
- docs 八步门禁全 PASS；srclint anti_hardcode PASS（57 文件/63 处显式豁免）；
- 阶段总结 `docs/交付成果/阶段总结-2026-12-07.md`（五节，AGENTS 阶段 6 第 6 条硬性件）。

## 3. 实施期修复记录（错误即重构的直接执行）

1. TotpVerifier 时钟未注入→测试正例全拒：构造注入 clock，login 统一 verifyAt(code, secret, now)；
2. derive 未处理 GeneralSecurityException→fail-closed 抛 IllegalStateException（禁回落弱哈希）；
3. OIDC 测试三处构造错（replace 打编码串/异主绑定预期反了/split 丢尾段）——按「测试禁抄实现」纪律判明是测试错，修正后真反例保留；
4. Spring Boot 4 拆包：@AutoConfigureMockMvc 在 webmvc.test.autoconfigure（jar 实体确认真实包路径）；
5. application.yml HERMITIX_PORT 未给默认→测试上下文加载失败：改 ${HERMITIX_PORT:8080}（HERMITIX_TMP_DIR 是安全边界仍强制无默认，不并放松）；
6. dgate 新规冲突：AGENTS 阶段 6 第 6 条日期型命名 vs 旧 -vN 后缀纪律——dgate 加 is_dated 例外（用户宪法优先）；delivery_gate EXPECTED 扩登记三份治理文档；
7. JS 多行拼接两度损坏 dgate.py（-v\d+ 反斜杠被吞）——改 python 侧补丁脚本（chr(92) 拼接）＋git restore 回滚先例。

## 4. 门禁口径增量

- dgate D3/D4：日期型 stem（阶段总结-YYYY-MM-DD）例外；
- delivery_gate：数据资料/产品设计事实卡、交付成果/阶段总结、方案文档/研发阶段重构规划登记入 EXPECTED（结构不断裂口径）；
- verify-all：本批后需重跑 handoff_index.py 自愈（README 未提交栏快照态随 commit 转正）。

## 5. 挂起与下一步

- Q1 持久化（AUTH-01 内存存储→切片 DDL＋可重复初始化，IR-13）建议随 S2 连片；
- Q2 OIDC AccountLinkStore 唯一约束落库时机同 Q1；
- Q4 production 装配替换 InMemoryAuthStores 随 Q1；
- 下一步第一动作：S2 AUTH-03 权限目录（FR-M02＋解法 M02＋原型 m02-01/02/03），复制 auth-slice.ps1 为切片门禁。

## 6. 验证证据

- mvnw 构建输出（BUILD SUCCESS）＋ surefire 七类报告（Tests run 40, Failures 0, Errors 0）；
- docs 八步门禁逐条 PASS 输出；anti_hardcode PASS（57 扫描/63 豁免/9 XML ns）；
- 阶段总结五节齐备；本交接经 handoff_numbering 校验（1..N 连续）。

