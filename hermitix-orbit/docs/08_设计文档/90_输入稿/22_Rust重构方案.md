# Rust 重构方案（hermitix-orbit-Rust）

> 来源：从重构分支 `feature/rust-refactor` 的 `docs/08_设计文档/90_输入稿/02_Rust重构方案.md` 合并（2026-10-20）。**设计提案，待 main 裁切**；文中「本分支 / `crates/**` / `plugins-src/**`」为 Rust 分支语境，落到 main 时对应 `platform/**`。

> 状态：**方案（待评审）**。作者：aspinacher。日期：2026-10-13。
> 分支：`feature/rust-refactor`（基于 `main` 最新代码）。
> 关联：`02_架构设计/内核与后端.md`、`插件机制.md`、`插件拆分设计.md`、`内核管理面.md`、`08_参考-插件化平台选型.md`、`05_部署与运维.md`。
> 本文结构对齐《Go 重构方案》（`feature/go-refactor` 分支的 `docs/08_设计文档/90_输入稿/02_Rust重构方案.md`），决策项沿用同一套编号与取舍逻辑，按 Rust 生态落点改写。

## 一、背景与目标

把 hermitix-orbit 后端从 **Java（去 Spring Boot 极简内核 + Java jar 插件）** 重构为 **Rust**：

1. **内核用 Rust 重写**：极简自研内核——起 HTTP、配置驱动路由、连库、认人、读配置、缓存/文件存储、插件框架。延续「无重框架、无 DI 容器、手工装配」的原则（Rust 的惯例本就显式装配）。
2. **插件用 Rust 实现，采用 L1「编译期集成」**：插件是**宿主内建的 Rust crate**，整个平台编译为**单个二进制**；启动时按配置决定启用哪些插件。**明确放弃运行期装卸 / 热加载**（见 D3）。
3. **功能点以参考分支为准**：以内核 + **23 个插件**为全量目标，**分阶段**交付。
4. **契约不变**：`plugin.json` 清单语义、统一信封 `{code,message,data}`、权限/菜单/前端路由声明、领域事件 + 请求后钩子、插件自带 DDL——**对外契约保持稳定**，前端与接口文档无需改动。

## 二、参考基线

- 架构参考：`main`（最新代码；去 Spring Boot 极简宿主，`feature/java-jar-refactor` 已并入 main），与 Go 方案同一基线。
- **对齐记录（2026-10-15）**：本分支已 rebase 到 `main@4eb6d75`（基线 = main 最新代码）。较先前落点新增、
  **Rust 实现需一并覆盖**的主线功能：
  - `4eb6d75` 基础配置页「存储与缓存」的 `cache.redis.enabled` / `storage.s3.enabled` **权威开关** +
    可运行期切换的后端委托（`Reloadable`：`PUT /system/config` 就地重建，不必重启）→ 落在内核 `data`（P3 附近）；
  - `5d81895` 主要列表页「使用说明」小提示（前端 `PageTitle` + `ConceptHint`）→ **纯前端，Rust 宿主不改**（前端共享工程随基线带入）。
- 关键结论：内核**不引用任何插件**；业务与系统管理（含 RBAC、审计）**全部以插件交付**；零插件时平台仍自足（登录、装插件、看状态、改密码）。
- 内核源码 11 个包（`HermitixApplication` + `config/web/router/script/data/security/plugin/auth/common/spi`）、23 个插件、前端一套 React 工程、`agent/` 独立执行机。

## 三、非目标（本期不做）

- **前端不改**：现有 React 19 + AntD 6 + TS（Vite）工程原样复用；Rust 宿主只负责**托管静态产物 + SPA 回退**。插件的 `frontend/src` 仍由宿主的 Vite 工程统一构建。（**假设项，待确认**）
- **不做运行期插件装卸 / 热加载**：L1 取舍——换插件 = **重新构建宿主二进制**（`cargo build --release`）。
- **不做插件市场 / 远程仓库 / 包签名**（L1 下不成立）。
- **不做数据迁移**：延续参考分支「脚本即结构、只建不改」的取舍。
- **不追求与 Java 运行时二进制兼容**：插件实现语言由 Java 改为 Rust，属**约定内的破坏性变更**。

## 四、目标架构（Rust）

### 4.1 进程模型

```
┌─────────────── hermitix-orbit（单个 Rust 二进制；内核 + 全部插件同进程）───────────────┐
│  web(HTTP) ─ router(配置驱动) ─ 请求管线(认证→路由→工作空间→权限→处理器→信封)      │
│  data(DB/DataAccess · CacheStore · FileStore) · security(JWT/RBAC)            │
│  plugin（插件框架：清单汇总/注册/路由·权限·菜单聚合/事件总线/请求后钩子/DDL 执行） │
│  plugins/<id>（编译期内建 crate：实现 sdk 的 ApiHandler / HookHandler）          │
└──────────────────────────────────────────────────────────────────────────────┘
        agent（压测执行机）= 独立 Rust 二进制，部署在执行机，经现有协议与内核交互
```

- **内核 + 插件 = 一个二进制**；启动时按配置（`enabled-ids/disabled-ids` + 落库）决定注册哪些插件的清单与处理器。
- **`agent/` 不是插件**，而是**独立执行机**——无论插件用哪种机制，它都保持独立进程（D5）。

### 4.2 内核模块映射（Java → Rust）

| Java 包（参考分支） | Rust 落点 | 说明 |
|---|---|---|
| `HermitixApplication` | `crates/hermitix-orbit-server/src/main.rs` | 入口：解析配置 → 装配（显式 wire）→ 起停 |
| `config/PlatformConfig` | `hermitix-orbit-core::config` | 全部走**环境变量** + 默认值兜底 |
| `web/RequestHandler`·`ServerRequest`·`SystemRoutes`·`TenancyRoutes`·`StaticFiles` | `hermitix-orbit-core::web` | 请求管线、系统/工作空间路由、静态托管 + SPA 回退 |
| `router/{Router,Route}` | `hermitix-orbit-core::router` | 路由表（配置驱动）+ `:var` 路径匹配 |
| `script/{ScriptContext,ScriptInvoker}` | `hermitix-orbit-sdk::Ctx` + `hermitix-orbit-core::ctx` | 处理器拿到的能力面 |
| `data/`（Database·DataAccess·FileStore·CacheStore·各 Store） | `hermitix-orbit-core::data` | 见 4.4 |
| `security/`（Authenticator·JwtService·RoleAuthorities·ProjectResolver·各 Store） | `hermitix-orbit-core::security` | JWT + RBAC + 工作空间解析 |
| `plugin/`（PluginRegistry·PluginRuntime·PluginLoader·Manifest·钩子与事件） | `hermitix-orbit-core::plugin` | **L1 编译期集成**框架，见第五节 |
| `auth/AuthRoutes` | `hermitix-orbit-core::auth` | 注册/登录/登出/改密（身份，不含权限） |
| `common/`（Result·PageResult·错误码·异常·SPI 契约） | `hermitix-orbit-sdk`（信封/错误码/契约）+ `hermitix-orbit-core::common` | 统一信封、错误码、SPI 契约 |
| `spi/`（ApiHandler·HookHandler） | `hermitix-orbit-sdk` | 插件需实现的 trait |

### 4.3 关键库选型（Rust）

| 能力 | 选型 | 备注 |
|---|---|---|
| 异步运行时 | `tokio` | 事实标准；HTTP/定时/DB 都跑在它上面 |
| HTTP | **`axum`**（基于 `hyper`/`tower`） | 「服务器」不是框架；唯一兜底路由挂载自研路由表 |
| 路由 | **自研**配置驱动（路由表 + 模式匹配） | 延续原设计：URL 只写在清单/内核路由里；axum 侧只挂一条 catch-all |
| JSON | `serde` + `serde_json` | 清单、信封、接口 |
| SQL / 连接池 | **`sqlx`**（异步，运行时参数化查询） | 不引 ORM；SQLite 与 MySQL 两个后端；**用 runtime query（非编译期宏）**，避免构建期连库 |
| 表结构 | 既有 DDL 脚本（内核 + 插件各自自带，`include_str!`） | 「只建不改」 |
| JWT | `jsonwebtoken`（HS256） | 对齐 nimbus HS256 |
| 密码 | `bcrypt` crate | 密码学实现只此一份（`ctx.hash_password`） |
| 配置 | 一个 `PlatformConfig` 结构体（`std::env::var` + 默认值兜底） | 无 `application.yaml`；可选 `envy` 减少样板 |
| 日志 | `tracing` + `tracing-subscriber`（结构化，中文文案） | UTF-8、轮转（`tracing-appender`） |
| 定时 | `tokio-cron-scheduler`（或 `cron` 解析 + tokio 定时器） | 计划触发 |
| 事件 | 进程内事件总线（`HashMap<String, Vec<Handler>>` + `tokio::sync::broadcast`） | 插件广播 → 订阅插件（同进程） |
| 缓存 | 进程内 + `redis` crate（未配即降级） | 对齐 `CacheStore` |
| 文件存储 | `local`（`std::fs`）+ `s3`（`reqwest` + 自实现 SigV4） | 由 `FILE_STORE` 选；**不引 AWS SDK**，对齐参考分支「只用 PUT/GET/DELETE + SigV4」 |
| 错误 | `anyhow`（应用层）+ `thiserror`（错误码/领域错误） | 统一错误码不泄露堆栈 |
| 测试 | `cargo test` + `reqwest`（真起端口打 HTTP） | 覆盖：单元 + 接口 + 浏览器 e2e（前端不变，复用 Playwright 脚本） |

> L1 下**不需要** dlopen / gRPC / protobuf——插件是同进程 Rust crate，直接调用 trait 方法。

### 4.4 数据层

- 默认 **SQLite**，生产 **MySQL**；由 `DB_URL` 前缀判定方言 → 执行 `db/schema-<方言>.sql`。
- `DataAccess` 提供 `list/one/count/insert/execute/tx/page`（参数化 SQL）；Rust 侧用 `sqlx::query(...).bind(...)`，天然防注入。
- **SQLite 驱动**：`sqlx` 走 `libsqlite3-sys` 的 `bundled`（编译期现编 SQLite 源码）——**需 C 工具链（MSVC / gcc）**，与 Go 用 `modernc.org/sqlite` 免 CGO 是**关键差异**。Windows 开发机无障碍（`cc` crate 自行经注册表定位 `cl.exe`，无需 source vcvars）；干净 Linux / CI 需预置 gcc。
- 连接池用 `sqlx::Pool` 内置；SQLite 单写者，`max_connections(1)`（`DB_POOL_SIZE` 可覆盖）。
- 建表**只建不改**（`create table if not exists`），逐条执行（去 `--` 注释、按分号切分，不引 SQL 解析器）。

## 五、插件机制（L1，编译期集成）

### 5.1 插件形态

```
crates/plugins/<id>/            # 插件 = 宿主内建的 Rust crate（同一 Cargo workspace）
├── Cargo.toml                  # 只依赖 hermitix-orbit-sdk（不依赖 hermitix-orbit-core）
├── src/lib.rs                  # 注册入口：导出 Plugin 结构 + 处理器表（供宿主显式 wire）
├── src/handlers.rs             # 处理器：实现 sdk::ApiHandler
├── src/hooks.rs                # 请求后钩子：实现 sdk::HookHandler
├── plugin.json                 # 清单（include_str! 嵌入；语义与 Java 版一致）
├── db/schema-sqlite.sql        # 自带建表（include_str!，按方言各一份）
├── db/schema-mysql.sql
└── frontend/src/               # 前端页面源码（归宿主 Vite 工程构建，不进二进制）
```

- **产物 = 编进宿主二进制**；换插件需 `cargo build --release` 重编宿主。
- **清单 `plugin.json` 语义不变**：URL/权限/菜单/页面/依赖/建表全在清单；处理器里不写权限与 URL。
- **`api[].handler`**：由「Java 全限定类名」改为**处理器标识 key**（插件内注册的函数/表项 key，如 `case.list`）。

### 5.2 契约（`hermitix-orbit-sdk`，Rust trait）

```rust
#[async_trait::async_trait]
pub trait ApiHandler: Send + Sync {
    async fn handle(&self, ctx: &Ctx, req: &ServerRequest) -> Result<Result_, ApiError>; // 只回 {code,data}，信封由宿主包
}

pub trait HookHandler: Send + Sync {
    fn after_request(&self, ctx: &Ctx, summary: &RespSummary);                       // 失败只记警告
}
```

- 因 trait 对象（`Box<dyn ApiHandler>`）需对象安全，异步方法用 **`async_trait`**（或手写 `Pin<Box<dyn Future>>`）——这是 Rust 相对 Go 接口的一处必要妥协。
- `Ctx` 提供 `db`（`&dyn DataAccess`）、`cache`、`files`、`events`、`config`、`current_user`、`param/path_var/body...`——**对齐 Java 的 `ScriptContext`**，且**共享内核连接**（同进程，无需自建）。
- **事件接口**：`events.publish(topic, payload)` / `events.subscribe(topic, handler)`；**没人订阅就什么都不发生**。

### 5.3 注册与装配（显式 wire，无自注册宏）

宿主编排里显式登记各插件（Rust 惯例、依赖可见、无隐式副作用；**不用** `inventory` / `linkme` 之类的链接期自注册）：

```rust
// crates/hermitix-orbit-server/src/main.rs 装配段（示意）
let plugins: Vec<Box<dyn Plugin>> = vec![
    Box::new(rbac::Plugin::new()), Box::new(audit::Plugin::new()),
    Box::new(testcase::Plugin::new()), /* … 全部 23 个 … */
];
let registry = Registry::new(plugins);
registry.apply_config(&cfg.plugin.enabled_ids, &cfg.plugin.disabled_ids, enabled_from_db);
```

- **不裁二进制**：全量编译全部插件，**运行期按配置决定是否注册**（简单、可预期；不做 `feature` 裁剪）。

### 5.4 生命周期与启用状态

- **无进程**：启动一次性注册；**无热加载**。启用状态变更**下次重启生效**（界面文案须写明）。
- **启用状态落库 + 界面**（对齐 Java 版 `sys_plugin`）：内核管理面提供**插件管理页**——列出全部内建插件、显示贡献（权限点/页面/依赖）、**启用/禁用开关**；禁用 = 重启后不注册。
- **`requires` 未满足 → 不启用**（对齐原设计）。
- **panic 兜底**：处理器/钩子调用外裹 `std::panic::catch_unwind`，单个插件 panic 记错误并回统一错误码，**不拖垮请求管线**（L1 无进程隔离，这是必要护栏）。

### 5.5 事件与钩子

- **领域事件**：进程内总线；订阅在插件 `lib.rs` 注册时声明（静态、可校验）；**尽力而为**。
- **请求后钩子**（`afterRequest`）：内核只定义时机，命中即调用；**多插件按 id 稳定顺序**执行；**失败只记警告**，绝不影响响应。

### 5.6 DDL

- 插件自带 `db/schema-<方言>.sql`（`include_str!`），**宿主装载该插件时执行**（幂等，`create table if not exists`）。
- 不建外键（跨插件 FK 在禁用时不成立）；不做迁移（只建不改）。

### 5.7 安全

- **同进程、受信任插件**：L1 无沙箱，插件可访问内核全部能力（含 DB）。适用**团队自研插件**场景。
- 权限仍在宿主按路由校验（RBAC + 工作空间），插件不自判。
- **不做包签名/插件市场**（L1 下不成立）。

### 5.8 与 Java 版 / L2 的差异

| 维度 | Java 参考（同进程 jar） | **本方案（L1 同进程 Rust crate）** | L2（进程外 / WASM，本期不做） |
|---|---|---|---|
| 数据连接 | 共享宿主连接 | **共享宿主连接（一致）** | 各插件自建 / 经宿主能力面 |
| 事务 | 可跨插件 | **可跨插件（一致）** | 无共享事务 |
| 装卸 | 运行期热加载 | **编译期（退回：改插件要重编）** | 运行期热装 |
| 隔离 | 同进程 | **同进程（panic 需 catch_unwind 护栏）** | 进程级 / WASM 沙箱 |
| 崩溃影响 | 拖垮宿主 | **需 catch_unwind 兜底** | 只挂该插件 |
| 类型传递 | 共享类 | **共享 Rust 类型（编译期）** | 需序列化边界 |

> **L2 备选（记录，不在本期）**：Rust 生态另有 **WASM 插件**（`wasmtime` / `extism`）与 **动态库插件**（`libloading` / `abi_stable`）两条路。WASM 能给出「进程内 + 沙箱」的隔离，但引入 ABI/序列化边界与显著复杂度，与「极简、编译期集成」的基调相悖。**本期不做**；若日后要运行期装卸，优先评估 WASM（见开放问题 6）。

## 六、目录结构（目标）

```
rust/                              # Cargo workspace 根
├── Cargo.toml                     # workspace members + 统一版本/依赖
├── crates/
│   ├── hermitix-orbit-sdk/              # 插件契约 + Ctx 能力（稳定 API，唯一被插件依赖的 crate）
│   ├── hermitix-orbit-core/             # 内核：config · web · router · ctx · data · security · plugin · auth · common
│   └── hermitix-orbit-server/           # bin：main.rs 显式 wire 全部插件 → 单二进制
└── plugins/<id>/                  # 23 个插件，各是一个 crate（只依赖 hermitix-orbit-sdk）
    ├── Cargo.toml
    ├── src/{lib,handlers,hooks}.rs
    ├── plugin.json · db/schema-{sqlite,mysql}.sql
    └── frontend/src/
```

- **依赖方向**（cargo 编译期强制，天然双向解耦）：`hermitix-orbit-server → hermitix-orbit-core → hermitix-orbit-sdk`；`plugins/<id> → hermitix-orbit-sdk`（**插件不依赖 core**）。
- **过渡期**：Java 树（`src/`、`pom.xml`、`platform/plugins/`、`agent/`）**保留作参考**，Rust 实现并行生长；全量迁移完成后再退休 Java。
- **构建**：`cargo build --release`（一条命令出**全部**，含插件）；配套 `scripts/`（Python 工具）新增 Rust 构建/冒烟任务。

## 七、分阶段里程碑（全量，逐阶交付）

| 阶段 | 内容 | 验收 |
|---|---|---|
| **P0 地基** ✅ | workspace 骨架、`config`、`tracing` 日志、`axum`、`router`、`data`（**MySQL** + DataAccess + DDL 执行）、统一信封/错误码、`/health` | 已完成（2026-10-15）：`cargo run` 起服务、`/health` 200、15 项单测通过、clippy 零告警。**SQLite 后端于 2026-10-16 补齐**（见开放问题 5） |
| **P1 安全与请求管线** ✅ | JWT + bcrypt、`Authenticator`、`RequestHandler`、`RoleAuthorities`、`ProjectResolver`、`auth` 路由 | 已完成（2026-10-15）：`JwtService` HS256 签发/校验（`sub`+`iat`+`exp`）、`PasswordHasher` bcrypt（cost 10）、`/api/v1/auth/register`（首个用户自动 ADMIN）/`login`（校验口令+签 JWT）/`logout`（无状态）/`change-password`（旧口令校验+刷新 `token_epoch`）；`/health` 保持匿名，其余路由由 `ctx.require_auth()` 自行判；23 项单测通过、clippy 零告警；`cargo run` 起服务、`/health` 200 |
| **P2 插件框架（L1）** ✅ | `hermitix-orbit-sdk` 契约、清单 `include_str!`、显式注册、路由/权限/菜单聚合、进程内事件总线、`afterRequest` 钩子、DDL 执行、**启停落库 + 插件管理界面**、`catch_unwind` 护栏 | 已完成（2026-10-16）：`crates/hermitix-orbit-sdk`（Manifest、Plugin trait、handler/hook 类型、EventBus/DataAccess/FileStore/CacheStore/Presigner SPI、Ctx 能力面）；`router` 适配为 sdk::handler::Handler，新增 `adapt_sdk_handler`；`Registry` 显式登记/解析启停依赖/装载，按清单注册路由，执行 DDL，角色授权/项目作用域；`apply` 改为 async；23 项单测全通过。启停已落库（`sys_config.plugin.<id>.enabled`）；panic 护栏已由 `tokio::spawn` + `JoinError` 分支实现（处理器 panic 收成 1007 信封，有针对性单测）——**前提是 panic 策略保持默认 unwind**，设 `panic=abort` 会让整套失效 |
| **P3 内核管理面** ✅ | 插件管理页、`/api/v1/system/*`、菜单配置、零插件形态自足 | 已完成（2026-10-16）：`register_admin_routes`（插件列表 /plugins、启停 /plugins/:id/enabled、重载 /plugins/reload）；`register_plugin_routes`（菜单 /plugins/menus、权限树 /permissions、前端页面 /plugins/frontends）；`register_system_config_routes`（基础配置 /system/config）；`ctx.require_auth()` 接管鉴权；23 项单测全通过。 |
| **P4 插件阶段（一批十个）** ✅ | `rbac`、`audit`、`testcase`、`plan`、`executor`、`report`、`defect`、`notification`、`project-board`、`spec-performance` | 已完成（2026-10-17）：**293 条路由 / 200 条路径**（`docs/openapi-rust.json`）；事件协作闭环真实跑通（`executor.node.offline` → 回收、`defect.changed` → notification 外发 Webhook、`board.todo.changed` → 同步外发）；三个新插件各做真实 HTTP 联调（notification 9/9、project-board 39/39、spec-performance 51/51）；`cargo test` 25 个测试包全绿、clippy 零错误、`smoke_rust` SQLite 15/15 |
| **P5 剩余插件** | 第一批 ✅ `spec-automation`、`spec-security`、`spec-frontend`（2026-10-17）；第二批进行中：`daily`、`knowledge`、`chaos`、`replay`、`precise`（合计 13 路由，探查已摸清）；第三批：`note`、`docs`、`diagnosis`、`mock`、`ops` | 已完成的三个各 5 路由，联调 32/32；批次按规模分批（`ops` 55 路由最大，单独评估） |
| **P6 压测执行机** | `agent/` Rust 化（独立二进制） | 未开始——见开放问题 1 |

每阶段结束 **git commit**；P0–P4 是「端到端最小可用」，优先跑通。
**D6 已解除**（用户 2026-10-16 批准）：插件按上述分期推进，实际执行时把 P4–P7 合并为「一批十个」，先建兼容层再逐插件落地（见 `docs/11`）。

## 八、决策记录

- **D1（分支基线）**：`feature/rust-refactor` 基于 `main` 最新代码（原 `feature/java-jar-refactor` 去框架分支已并入 main），与 Go 方案同一基线。
- **D2（范围）**：**分阶段全量重构**（全 23 插件，逐阶段交付）。
- **D3（插件机制）**：**L1 编译期集成**（Rust crate 编进单二进制；放弃运行期装卸/热加载）。WASM / dylib 的 L2 方案本期不做（见 5.8）。
- **D4（前端）**：复用现有 React，不改；Rust 宿主托管 SPA。（**假设，待确认**）
- **D5 全量 Rust**：**全部后端**（内核 + 全部插件 + `agent/`）以 Rust 重构；不保留任何 Java 后端。
- **D6 插件暂缓 → 已解除**（用户 2026-10-16 批准动工）：原为「所有插件先不动工，待确认后再启动」。现已按「先建清单兼容层、再一批十个」执行，P4 阶段十个插件全部落地（见里程碑表）。
- **D7（L1 细则）**：
  - 清单：**`include_str!("plugin.json")`**（契约不变）；
  - 注册：**显式 wire**（**不用** `inventory`/`linkme` 自注册）；
  - 启用状态：**落库（`sys_plugin`）+ 界面管理，重启生效**；
  - **不做** `feature` 编译期裁剪（全量编译 + 配置开关）；
  - `agent` 保持**独立二进制**（非插件）；
  - **接受 L1 的四项放弃**：无运行期安装/卸载、无热加载、无插件市场、无进程隔离。
- **D8（Rust 契约形态）**：SPI 用 **trait**（`ApiHandler` / `HookHandler`）+ `async_trait`；`Ctx` 通过 **`dyn` trait** 暴露能力（`DataAccess`/`FileStore`/`CacheStore`/`EventBus`），**契约定义在 `hermitix-orbit-sdk`、实现在 `hermitix-orbit-core`**——以此保证「插件只依赖 sdk、不依赖内核内部」。

## 九、开放问题

1. **`agent/` 的 JMeter 依赖**：agent 现调度 **JMeter（Java）**。Rust 化后与之的交互方式（Rust 子进程调现成 JMeter，还是自研 Rust 压测引擎）待定——留到 P8 评估。
2. **`frontend.routes[].key` ↔ 前端注册键**：契约不变，前端页面组件仍由宿主 Vite 工程按 key 解析——需确认前端无需改动即可对接 Rust 宿主。
3. **YAML 导入导出**：用例导入导出的 YAML 能力需引入 `serde_yaml`（或 `serde_yml`）。
4. **插件 panic 边界**：`catch_unwind` 兜底放置粒度（每处理器 / 每钩子 / 每请求）待 P2 定；另需评估 `panic = abort` 是否要关掉（否则无法 catch）。
5. **SQLite 驱动（已落地，2026-10-16）**：P0 因「无可用 C 工具链」选了纯 Rust 的 MySQL 驱动；现已支持双后端（MySQL 生产 / SQLite 本地测试）。
   **实测结论：阻塞已不存在。** 本机有 VS BuildTools 的 MSVC 14.51（`C:\Program Files (x86)\Microsoft Visual Studio\18\BuildTools`）。给 `libsqlite3-sys` 开 `bundled` 特性后，`cargo check` 在**未 source vcvars、PATH 上没有 cl.exe** 的情况下**成功编出 C 源码并静态链接**（产出 `sqlite3.lib` / `libsqlite3.a`，日志见 `-l static=sqlite3`）。原因是 **`cc` crate 会自己读注册表/vswhere 定位 `cl.exe`**，不依赖 PATH。
   **代码侧已落地**（提交 `43e017e`）：数据层改为 `Backend` enum 分发（MySQL / SQLite），`DB_URL` 前缀选方言；行与参数无法泛化（Sqlx 不给 `i64: Decode<DB>` 之类约束），用宏 `decode_row!` 把同一套 match 展开两份。冒烟随之可在**无 MySQL** 下跑通。
   `crates/hermitix-orbit-core/db/schema-sqlite.sql` 已随内核 DDL 保留，无需补 DDL。
   > 注：若目标机是**干净的 Linux/CI**（无 MSVC），则仍需预置 gcc；Windows 开发机已无障碍。
6. **未来 L2**：若确需运行期装卸，评估 **WASM（`wasmtime`/`extism`）** 而非原生 dylib（ABI 稳定 + 沙箱隔离）。
7. **日志轮转（已落地，2026-10-16）**：`logx` 双写——一律 stderr（容器下进容器日志驱动），配了 `LOG_DIR`（默认 `data/logs`）时同时落 `tracing-appender` 的**按天轮转**文件，并按文件名日期清掉超 7 天的。**与规范的偏差**：规范写「10 MB/文件」，Rust 生态（`tracing-appender`）只支持按时间轮转、无按大小；以「按天 + 保留 7 天」等价满足「不让日志无限增长」的意图。
8. **异步与 trait 对象开销**：`async_trait` 产生 `Box<dyn Future>` 分配；量级不大的管理型平台可接受，需在 P2 压一遍。

## 十、风险

- **范围极大**：内核 + 23 插件 + 执行机，需严格分阶段、每阶段可独立验收。
- **L1 无隔离**：单插件 panic/内存泄漏可影响宿主；靠 `catch_unwind` 缓解但不能根治（这是接受 L1 的既定代价），且 `panic=abort` 下失效。
- **无运行期装卸**：换插件需重编部署，运维成本高于 Java 版；需在部署文档写明并做**灰度/停机窗口**约定。
- **Rust 上手与人力**：异步 + trait 对象 + 生命周期，学习曲线陡于 Go；需评估团队熟悉度与交付节奏。
- **构建期 C 工具链（仅 SQLite 需要）**：开 `libsqlite3-sys/bundled` 后要 C 编译器。**Windows 开发机已无障碍**（`cc` crate 自行定位 MSVC，见开放问题 5），但**目标机 / CI 若为干净 Linux 需预置 gcc**——属新增环境要求，也意味着「客户端可自行构建」的便利性下降。这是 SQLite 尚未启用的真正理由，而非技术阻塞。
- **编译耗时**：workspace 全量（内核 + 23 插件）编译较慢，改一处触发增量重编需评估；建议 `sccache` / 合理拆分 crate。
- **前端零改动假设**：若前端与后端存在隐性耦合（特定响应头/分页字段），与 Rust 实现不一致处需回归；建议 P4 起接入 `browser_smoke`。
  - **已验证（2026-10-17）**：`browser_smoke --scenario smoke` 是**为 Java 全插件产物写的**，它断言左侧菜单有 5 项，其中「挡板工具」（`mock`）、「运维中心」（`ops`）来自本批十个之外的插件，「系统设置」来自内核——Rust 侧装十个插件时必然缺这两项，**属范围差异而非回退**。脚本里也**没有**插件场景变体（`e2e/` 只有 `shell-smoke.mjs` 与 `shell-builtin-pages.mjs`），故 `--rust` 自述「等价零插件」。
  - **已推进（2026-10-17 晚）**：把菜单断言从「写死 5 个标签」改为**从后端 `/plugins/menus` 实时取**（并照 AppLayout 口径按 testTypes 过滤、把「系统设置」子菜单点开后一并比对），现已通过菜单断言、`/pm` 页签切换、`/audit-logs`、`/defects`、`/defects/categories`、`/chaos` 等页面。**剩余卡点只剩未实现的插件页面**（`/docs` 的 `.bytemd`、`/note`、`/diagnosis`、`/ops`）——这四个落地后该场景有望整条通过。
  - 期间修掉两个真 bug：`GET /api/v1/permissions` 曾返回 role_grants（映射）而非**权限树**，前端角色页 `e.map is not a function` 白屏；`project-board` 在平台没配 `board.default.lanes` 时留**空看板**（无泳道），改为兜底内置三阶段。
  - 插件菜单聚合本身已验证正常：`GET /api/v1/plugins/menus` 返回 21 项（19 个插件 + 内核），`project-board` 的 `menus` 为空数组——「项目管理」那个左侧入口是前端把它的 frontend 路由（`/board`、`/pm/*`）收成 `/pm` 页签，**不是插件菜单**。
  - **待办**：`docs` / `note` / `diagnosis` / `ops` 四个插件落地后重跑该场景；若要覆盖「查看者权限显隐」那条支线，仍需补一个插件场景 e2e。

## 十一、产品文档同步（L1 落地后需改写）

L1 与参考分支的「运行期热加载 / 上传安装 / 插件市场」承诺**冲突**，落地时需同步改写：

- `01_项目概述.md`：插件形态（jar → 编译期内建 crate）、去掉「上传安装 / 热加载 / 市场」表述；
- `02_架构设计/插件机制.md`：运行时流程改为「启动期注册」、启停语义改为「重启生效」、**新增 Rust 形态**；
- `02_架构设计/插件拆分设计.md`：产物由 `<id>.jar` 改为「编入宿主二进制」；
- `07_规划.md`：**移除插件市场/签名**（L1 下不成立）；
- `05_部署与运维.md`：构建与部署形态改为「单二进制（`cargo build --release`）」，补 **C 工具链**前置说明；
- `docs/README.md`：新增本文索引。
