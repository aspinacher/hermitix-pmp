# SSO 对齐方案（hermitix-orbit-Rust）

> 来源：从重构分支 `feature/rust-refactor` 的 `docs/08_设计文档/90_输入稿/03_SSO对齐方案.md` 合并（2026-10-20）。**设计提案，待 main 裁切**；文中「本分支 / `crates/**` / `plugins-src/**`」为 Rust 分支语境，落到 main 时对应 `platform/**`。

> 状态：**S1–S3 已交付；S4（SAML）本轮放弃**。作者：aspinacher。日期：2026-10-16（S1–S3 落地更新）。
> 分支：`feature/rust-refactor`。关联：`09_Rust重构方案.md`。
> 目标：把内核认证的**最后一块**——SSO（OAuth2/OIDC + LDAP/AD + SAML 2.0）——对齐主线（Java 参考实现）。

## 一、背景与现状

主线（Java）的内核认证面除口令登录外，还有一整套 **SSO 登录方式**（`auth/sso/`）：
登录页展示已启用的登录方式、发起授权跳转、接收回调、把外部身份**链接**到本地用户并签发 JWT；
平台管理员可增删改查登录方式、连通性测试。

Rust 侧现状（2026-10-16，S1–S3 已交付）：**内核认证面已全部对齐**——口令/TOTP/验证码/锁定 + **SSO 的配置面 / OAuth2-OIDC / LDAP-AD** 均已在 Rust 落地。
**唯一剩余缺口是 SAML（S4）**，本轮放弃（见第四、六节）。

**数据面已就绪**：`sys_login_provider`、`sys_user_identity` 两张表与 `kernel.loginProvider.*` 一组 SQL 已随内核 DDL 带入 Rust（`crates/hermitix-orbit-core/db/`），本阶段无需改表。

## 二、参考基线（Java 实现）

| Java 文件 | 职责 |
|---|---|
| `auth/sso/SsoRoutes.java` | 路由与编排（见第三节） |
| `auth/sso/OAuthClient.java` | OAuth2/OIDC：code→token→userinfo |
| `auth/sso/OAuthPresets.java` | 预设（GitHub / GitLab / Google / 企业微信 / 钉钉 / 飞书）的端点与 scope |
| `auth/sso/LdapAuth.java` | LDAP/AD 绑定校验 + 属性映射 |
| `auth/sso/SamlSp.java` | SAML SP：AuthnRequest 生成、ACS 响应解析与**断言签名校验**（本轮不实现） |
| `auth/sso/SsoState.java` | 无状态 `state`（签名，防 CSRF） |
| `auth/sso/SsoUserService.java` | 外部身份 ↔ 本地用户：链接已有 / （可选）自动建号 |

登录方式类型（`TYPES`）：`OAUTH2 / OIDC / GITHUB / GITLAB / GOOGLE / WECOM / DINGTALK / FEISHU / LDAP / SAML`。

## 三、路由清单（对齐目标）

**公开（`addPublic`，登录页用）**
- `GET /api/v1/auth/providers` —— 已启用登录方式，**只回 id/type/name/mode**（无密钥）；`LDAP → mode=CREDENTIAL`，其余 `REDIRECT` ✅
- `GET /api/v1/auth/sso/{id}/authorize` —— 302 跳到 IdP 授权页 ✅
- `GET /api/v1/auth/sso/{id}/callback` —— OAuth 回调（code→token→userinfo→用户→JWT→回跳前端）✅
- `POST /api/v1/auth/sso/{id}/saml` —— SAML ACS ⛔ 本轮放弃
- `POST /api/v1/auth/sso/{id}/ldap` —— LDAP 凭据登录 ✅

**管理（`requireAdmin`）**
- `GET /api/v1/login-providers` —— 列表（**密钥掩码** `******`） ✅
- `POST /api/v1/login-providers` —— 新建（校验必填项） ✅
- `PUT /api/v1/login-providers/{id}` —— 改（密钥留空 = 保留旧值） ✅
- `DELETE /api/v1/login-providers/{id}` —— 删 ✅
- `POST /api/v1/login-providers/{id}/test` —— 连通性测试 ✅（LDAP 分支为真实连通探测，其余类型为必填项自检）

## 四、分阶段交付

> 原则：**先能配、再看得到、最后能登**；按协议从简单（OIDC/OAuth2）到复杂（SAML）推进，每阶段可独立验收。

### 阶段 S1：登录方式管理面（无出站请求） ✅
- `login_provider` 存储 + 管理 CRUD（含掩码、留空保留密钥、必填校验）+ `/auth/providers` 公开列表。
- **验收**：管理页可增删改查；`/auth/providers` 只回非敏感字段；纯 DB + 路由，**不引入任何新依赖**。
- **落地**（`cd80e58`）：`crates/hermitix-orbit-core/src/sso.rs` 的配置面部分，无新依赖。

### 阶段 S2：OAuth2 / OIDC（+ 六个预设） ✅
- 引入**出站 HTTPS 客户端**（见第五节依赖）。
- `OAuthClient`（code→token→userinfo）、`OAuthPresets`（六家预设）、`SsoState`（签名 state）、`SsoUserService`（链接/建号）。
- `/auth/sso/{id}/authorize` + `/callback`；回调成功签发 JWT 并 302 回前端（前端已有 `SsoCallback.tsx` 对接）。
- **验收**：至少 Google（OIDC）+ GitHub（OAuth2）跑通登录回跳；state 校验、错误回跳可用。
- **落地**（`5126376`）：`reqwest`(rustls-tls) + `sso.rs`；冒烟已验 authorize 302 带 state/redirect_uri、伪造 state 回 error。**真 IdP 回跳未验**（需真实 OAuth 应用）。

### 阶段 S3：LDAP / AD ✅
- 引入 **LDAP 客户端**（见依赖）；`LdapAuth`（bind 校验 + 属性映射）。
- `/auth/sso/{id}/ldap`（凭据登录）+ `/login-providers/{id}/test` 对 LDAP 的连通校验。
- **验收**：对一台测试 LDAP/AD 用 `smoke_sso.py` 跑通登录。
- **落地**（`32c53eb`）：`ldap3` + `sso.rs`；冒烟已验「指向不可达目录 → 干净回 1001，不 500」。**真实 bind 成功路径未验**（无测试目录）。

### 阶段 S4：SAML 2.0（**风险最高，最后做**） ⛔ 本轮放弃
- 引入 **XML 解析 + 断言签名校验**依赖；`SamlSp`（AuthnRequest、ACS 解析、签名校验、条件/受众校验）。
- `/auth/sso/{id}/authorize`（SAML 分支）+ `/auth/sso/{id}/saml`。
- **验收**：对一台测试 IdP（如 Keycloak）跑通；签名校验有针对性单测。
- **放弃理由**：Rust 生态**没有可信的纯 Rust XML 断言签名校验库**。可用路径只有两条——引入 `xmlsec`/`openssl`（**C 依赖**，与 09 方案「避开 C 工具链」的既定取舍直接冲突），或自研签名校验（**安全关键**，出错即伪造登录）。两者都不适合在一轮 SSO 对齐里顺手做。
- **后续**：若要补，需**单独立项**选型（含是否接受引入 C 依赖）；在此之前前端 `LoginProviders.tsx` 的 SAML 选项虽可配，但登不进去。

## 五、依赖与取舍（Rust 生态落点）

> 现状（S1–S3 落地后）：已引入 `reqwest`（rustls-tls）与 `ldap3`（tls-rustls），**均为纯 Rust、无 C 工具链**——09 方案的取舍守住了。

| 能力 | 选型（已落地） | 备注 |
|---|---|---|
| 出站 HTTP + TLS | `reqwest 0.12`（`rustls-tls`） | **rustls 纯 Rust，无 C 工具链**（不用 native-tls/openssl） |
| LDAP/AD | `ldap3 0.11.3`（`tls-rustls`） | 纯 Rust；**必须锁 0.11.x**，见下方坑 |
| SAML 断言校验 | ——（本轮放弃，见 S4） | 无可信纯 Rust 方案 |
| 现有可复用 | `hmac`/`sha1`/`sha2` | `SsoState` 的签名复用 HMAC-SHA256（与图形验证码同源） |

**`ldap3` 版本坑（2026-10-16，值得记住）**：`ldap3 0.8.x` 会编译失败——它**无条件**依赖 `tokio 0.3` → `mio 0.7` → `ntapi`，而 `ntapi` 在 rustc 1.99 下报 `E0793`（packed struct 未对齐引用）。这不是**可选特性**造成的（关掉 TLS 也没用），只能换大版本。`0.11.x` 已迁到 tokio 1.x，正常。

**新增 C 工具链风险**：全部候选均可选纯 Rust 实现，预期**不触发** 09 方案的 C 工具链问题；但需在 CI 预置时确认（与 sqlite bundled 同类注意）。

## 六、决策记录

- **D-SSO-1 阶段取舍**：**已做 S1+S2+S3**。原建议「首期只做 S1+S2」，LDAP 因依赖已就绪（`ldap3`）、冒烟脚本也已有断点，一并做掉了。
- **D-SSO-2 自动建号**：**支持 `auto_create`，默认开**（与 Java 列的 `default 1` 一致）。建号**不给角色**，需管理员后续授权（前端 tooltip 已写明）。
- **D-SSO-3 依赖边界**：出站客户端用 **`reqwest` + rustls**（省事且纯 Rust，符合原建议）。
- **D-SSO-4 SAML 合规**：**本轮放弃 SAML**。无可信纯 Rust 签名校验方案；引入 C 依赖违背 09 方案取舍，自研签名校验又不适合顺手做。若要补需单独立项（见 S4）。
- **D-SSO-5 密钥保管**：**与 Java 保持一致**（`client_secret` 等明文列），加密另立议题。

## 七、开放问题（S1–S3 落地后的实际情况）

1. **出站请求的超时/重试/UA**：已定 —— OAuth 出站 **15s 超时**、LDAP **5s 超时**（快速失败，让冒烟的「不可达目录」断言不被拖住）；未设 UA（IdP 侧未报问题）；**无重试**（授权码流重试易放大副作用）。
2. **回调 base URL**：已实现 —— 按请求的 `X-Forwarded-Proto` / `X-Forwarded-Host` 推导（`HttpRequest.host` / `scheme`），无则回落请求本地地址。**多实例 / 反代下的完整推导待实测**。
3. **前端零改动假设**：**已验证成立** —— 冒烟里 `Login.tsx` 的 authorize 跳转、`SsoCallback.tsx` 的 `?token=`/`?error=` 形状均按零改动跑通。
4. **测试**：新增 `--task smoke_rust`（原只有 Java 的 `api_smoke`），**复用 `smoke_sso.run` 的同一条断言**，Java/Rust 口径不漂。**仍需真实 IdP / LDAP 目录**才能验成功路径。
5. **LDAP 邮箱属性**：已读取——bind 成功后按 `ldap_attr_username` 配的属性名回读该条目（`Scope::Base`），取不到则留空，不影响登录。

## 八、验收总口径

各阶段结束 `cargo test` 全绿、`clippy` 无新增告警、`git commit`；S2 起接入 `smoke_sso.py` 做端到端冒烟；S4 另加签名校验的针对性单测。

**当前验证状态**：`cargo test` 76 项全绿、`clippy`（sso.rs）零告警、`smoke_rust` 15 项全绿、`unittest`（scripts）24 项通过。
**未覆盖**：S2 真实 IdP 回跳、S3 真实 LDAP bind 成功路径——需测试环境（GitHub/Google OAuth 应用、一台测试 LDAP/AD）。
