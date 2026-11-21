# 41 迁移方案：Jetty→Netty 与 sqlite→MySQL+MyBatis+Flyway

> 状态：**方案（P1 产出，未施工）** · 日期：2026-11-18 · 施工窗口：P2（orbit Jetty→Netty、orbit sqlite→MySQL+MyBatis 两项）
> 依据：四项目统一技术风格规范 v1 §1（硬性约定 4/5/6）、§4（Netty 规范）、§5（MySQL+MyBatis 规范）——见 PMP 工作区 `docs/统一技术风格规范-v1.md`。
> 本册只出方案不施工（P1 范围）；P1 已落的机械层（groupId/JDK25/包前缀 .orbit）见当日改造提交。

## 一、现状盘点（P1 实测，2026-11-18）

**Spring**：全仓 **0 命中**（pom/源码/资源/脚本）——规范 §1 第 4 条在 orbit 无清除项。

**Jetty**（服务端）：唯一依赖坐标 `org.eclipse.jetty:jetty-server:12.1.12`（app/backend/pom.xml）。代码触点 9 个主类 + 3 个测试：

| 文件 | Jetty 触点 |
|---|---|
| `HermitixApplication` | `new Server(port)` + `ServerConnector` + `GzipHandler` 装配启动 |
| `web/RequestHandler` | 核心请求管线（认证→路由→权限→处理器→统一信封）的 Handler 实现 |
| `web/MultiPartForm` | multipart 解析（4 处 Jetty 类型引用） |
| `web/SseHub` / `web/SseConnection` | SSE 长连接广播（2+2 处） |
| `web/StaticResourceHandler` / `web/StaticFiles` | 静态托管 |
| `web/CorsPolicy` / `web/TraceContext` | CORS / traceId（少量类型引用） |
| `logback.xml` | `org.eclipse.jetty` logger 调级（迁移时改 netty） |
| 测试 | `ApiIntegrationBase` / `ContractDrivenApiTests` / `SmokeSupport`（经应用内嵌服务） |

关键事实：**路由本就是自研**（`web/Router`，非 servlet 体系）——迁移面集中在 I/O 适配层，业务/插件层零改动。

**sqlite**（持久层）：驱动 `org.xerial:sqlite-jdbc:3.50.3.0`（compile scope）；**MySQL 驱动已 runtime 在位**（`com.mysql:mysql-connector-j:9.7.0`），compose `db` 服务＝`mysql:8.4`（生产方言）。运行形态：

- `PlatformConfig`：`DB_URL` 前缀判方言（默认 `jdbc:sqlite:./var/data/hermitix-orbit.db`；sqlite 池=1、其他=10）。
- `Database`：HikariCP + 参数化 SQL（query/queryOne/count/execute/transaction/insert 返主键）。
- `DataAccess`：事务绑线程（防 sqlite 池=1 时闭包内另借连接自锁）。
- `SchemaInitializer`：内核 `db/schema-<方言>.sql` 整脚本执行；`SqlCatalog`：`db/sql/kernel.sql` key 目录。
- `PluginRuntime.runSchema`：插件 `db/schema-<方言>.sql` 按方言执行；`sql/<name>-<dialect>.sql` 同 key 覆盖机制（双方言差异兜底）。
- 测试：全部集成测试默认 sqlite（数十个测试类）；每插件自带 `db/schema-sqlite.sql` + `db/schema-mysql.sql`。

**结论**：建表脚本双方言已备、MySQL 驱动/compose 已备——MySQL 化的主要工作不在建表，而在 ①MyBatis 化数据访问 ②Flyway 版本化 ③测试基座换 MySQL ④存量 sqlite 数据搬迁。

## 二、Jetty → Netty（规范 §4，对标 netty.io）

### 2.1 目标架构

`ServerBootstrap`（boss/worker EventLoopGroup 分离）→ `HttpServerCodec` → `HttpObjectAggregator`（设聚合上限）→ `HttpContentCompressor`（替代 GzipHandler）→ 业务 Handler。业务处理投**虚拟线程池**（`Executors.newVirtualThreadPerTaskExecutor()`，JDK25 §3），EventLoop 内不阻塞；`IdleStateHandler` 读空闲心跳；`shutdownGracefully()` + 在途请求排空后停机；HTTP 路由表集中注册（沿用 `Router`）。

### 2.2 组件映射与改动面

| Jetty 现件 | Netty 处置 | 改动量 |
|---|---|---|
| Server / ServerConnector / GzipHandler | ServerBootstrap + HttpContentCompressor；新建 `server` 包（规范子包语义） | 新写 |
| RequestHandler 管线 | 业务逻辑（认证/路由/权限/信封）**原样保留**；仅 Jetty API 适配层重写（Request/Response 抽象 → ByteBuf/HttpObject） | 适配层 |
| MultiPartForm | 自研解析器，核对 4 处 Jetty 类型引用后可原样保留 | 微改 |
| SseHub / SseConnection | Netty chunked 写；断连感知 `channelInactive` | 中改 |
| StaticFiles / StaticResourceHandler | `FileRegion`/sendFile 零拷贝 | 中改 |
| CorsPolicy / AccessLog / TraceContext / Router | 自研层，与容器无关 | ≈0 |

### 2.3 步骤（建议序）

1. 依赖：`netty-codec-http` + `netty-handler`（版本与 hermitix-mock 对齐，4.1.x 最新）；版本入 backend properties。
2. 新建 `server` 包 Netty 引擎，加 `SERVER_ENGINE=jetty|netty` 环境开关（CLAUDE.md 第 7 条：做成可切换的，回滚成本低）。
3. 按「请求管线 → SSE → multipart → 静态 → 压缩」逐件搬迁，每件双引擎各跑一轮集成测试。
4. `api_smoke` + 全量集成测试双引擎全绿后，切默认 netty；稳态后删 Jetty 依赖与旧引擎及 logback 调级。

### 2.4 风险

- HTTP/1.1 细节：100-continue、chunked 上传、keep-alive 连接计数、大文件流式落盘阈值（防聚合 OOM）。
- SSE 断连语义差异（Jetty vs `channelInactive`）；半包/粘包由 codec 承担但需回归。
- traceId 现走 MDC（ThreadLocal）——顺路评估 ScopedValues（规范 §3）。
- Windows 本机与容器行为差异：验证一律容器（CLAUDE.md 20）。

### 2.5 工作量评估

I/O 层 3–4 人日；SSE/上传/静态回归 2–3 人日；Router/插件/业务层 ≈0（自研抽象已隔离）。**合计约 1 周**。

## 三、sqlite → MySQL + MyBatis + Flyway（规范 §5，对标 mybatis.org / HikariCP）

### 3.1 目标形态

`SqlSessionFactory` 全局单例（`SqlSessionFactoryBuilder.build(properties)` 装配，无 Spring 官方路径）；mapper **XML 为主**；HikariCP 已在（池参数按内存保守配置）；迁移一律 **Flyway（V1..Vn 追加不改历史）**；`sqlite-jdbc` 降为 **test scope**（规范 §1 第 6 条，h2/sqlite 仅测试）。

### 3.2 步骤（建议序）

1. 依赖：`mybatis` + `flyway-core`/`flyway-mysql`，版本统一入 backend properties。
2. 内核基线：`V1__baseline.sql`＝**冻结**现行 `db/schema-mysql.sql` 内容；`DB_URL` 为 mysql 时 `SchemaInitializer` 改调 Flyway migrate；sqlite 路径仅保留服务测试。
3. store 层：`data/` 各 Store 逐个改 Mapper 接口 + XML；过渡期 `Database` 保留为事务桥；`SqlCatalog` 脚本类 SQL 逐个评估收编。
4. 插件侧（26 个插件）：推荐**内核集中收集插件 `classpath:db/migration` 统一执行**（history 表按 `<pluginId>_` 前缀）——插件类加载器隔离使「插件各自起 Flyway」成本高且版本序难控；现行 `runSchema` 改为迁移模式后，新装插件=执行其未应用的版本。
   > ⚠ **S-310 废弃标注（2026-11-21）**：动态装插/热加载已删除（43 册）——插件随应用构建部署，迁移只在启动期跑一次；本句中「新装插件」路径不再存在。
5. 存量数据：`var/*.db`（sqlite）→ 一次性 ETL 脚本（建议入 hermitix-kit：`hx orbit migrate-sqlite`，P2）；新部署直接 Flyway。
6. 测试：MySQL 集成测试标注 Testcontainers 方案（规范 §11，P2 落地）；现有 sqlite 测试保留为 test-scope 双方言回归，逐步改写。

### 3.3 风险

- 方言差异（`insert or ignore` / `from dual` / datetime 默认值 / 自增）：现有 `sql/<name>-<dialect>.sql` 同 key 覆盖机制继续兜底。
- 事务语义：sqlite 池=1 线程绑连接 vs MySQL 池=10——`DataAccess.tx` 传播需重验，防「闭包内另借连接」回潮。
- Flyway checksum 纪律：历史 V 不可改（规范 §5）——P1 未动任何 `db/*.sql`，checksum 无损 ✓。
- 插件热装载与 schema 版本次序；插件卸载不回滚（与现行为一致）。
- Grafana 直读 MySQL 的业务面板：表结构不变则无感（`deploy/observability` 无需改）。

### 3.4 工作量评估

内核 store 2–3 人日；26 插件 SQL/Mapper 收编 3–5 人日；测试基座 2–3 人日；ETL+文档 1–2 人日。**合计约 1.5–2 周**。

## 四、与 P1 的衔接 / P2 建议

- P1 已落（机械层）：groupId 统一、JDK 17→25（jmeter-plugin release 8 例外）、包前缀插 `.orbit`（770 文件）；本册＝方案交付。
- P2 顺路项：JDK25 特性改造（§3：record/sealed+模式匹配/虚拟线程/ScopedValues）；jacoco 0.8.12 在 JDK25 下跑测试的兼容性验证（必要时升版本）；dependencyManagement 收口（现版本散在 backend properties，根 pom 无 dependencyManagement）；orbit 版本 0.0.1→**0.1.0**（包前缀属破坏性变更，规范 §11 版本纪律）。
