---
name: hermitix-orbit-plugin-system
description: "hermitix-orbit 插件机制（当前＝Java jar + SPI ApiHandler + 每插件 URLClassLoader）：清单 / 构建 / 建表 / 启停热加载 / 权限 / 解耦要点"
metadata:
  node_type: memory
  type: project
---

hermitix-orbit 插件机制（**当前形态 = Java jar**；早期「Groovy 脚本 + 现场编译」形态已废弃，别再引用）。

- **清单 `plugin.json`**：`api[].handler` = 实现 `com.bb_docs.hermitix.orbit.spi.ApiHandler` 的**类全名**；
  钩子用 `hookHandlers`。清单另声明 `permissions / roleGrants / menus / frontend.routes / schema / requires`。
- **产物 = `<id>.jar`**（classes + plugin.json + `db/*.sql` + `sql/*.sql`）；运行时扫描插件目录里的 `*.jar`，
  **每插件一个 `URLClassLoader`**（父 = 应用类加载器）。建表脚本**直接从 zip 条目录入**（别经类加载器，
  否则父加载器上同名 `db/schema-sqlite.sql` 会挡住）。
- **⚠️ 插件 `lib/` 是死路**：`PluginLoader.loadJavaArchive` 只用**插件 jar 这一个 URL** 建 URLClassLoader，
  宿主侧**没有任何代码读插件的 `lib/`**（`PluginInstaller` 只落盘、`PluginRuntime` 只读条目；清单也无 `lib` 字段）。
  **第三方 jar 只有两种放法**：shade 进插件 jar，或进宿主 classpath（`pom.xml` 声明依赖）——2026-11-02 实测确认。
- **构建**：`app/plugins/<id>/` 由 pom 的 build-helper 作**额外源码根**，随 `mvn compile` 一起编译进应用；
  Go 工具的 `build_plugin` 只把 **`target/classes` 里已编译的类** + 清单 + SQL 打进 `plugins/<id>.jar`，
  宿主 fat jar 用 shade 排除这些包。**改了插件 Java 源码必须先 `mvn compile`/`package` 再 `api_smoke`**，
  否则 jar 里是旧类（`build_plugin` 不编译、打包失败还会静默跳过）。
- **建表**：清单 `schema.{方言}`（`db/schema-sqlite.sql` / `db/schema-mysql.sql`）由内核在**启动期**执行，
  语句只用 `create table if not exists`——**加了列老库不会自己补**，重构期口径是**改 DDL → 库重建**
  （见 [[hermitix-orbit-verify-deployed-artifact]]）。**无 ORM、无 `ddl-auto`**：数据层是手写 JDBC
  （`data/Database.java` + `DataAccess.java`），DDL 手写在两方言脚本里，没有导出工具。
- **SQL 外置**：全部语句住 `sql/*.sql`，代码按 key 引用（`SqlCatalog`，key 全局唯一、跨插件撞名即报错）。
  坑见 [[hermitix-orbit-sql-pitfalls]]。
- **启停**：状态持久化在插件目录 `plugins/.state.json`，**优先于**配置；`PUT /api/v1/plugins/{id}/enabled`
  触发**热加载**（原地重建应用上下文——为的是能新增表）。重载线程必须非守护，否则关掉 Web 后 JVM 退出。
- **权限**：内核管理面用 `ctx.requireAdmin()`（内核锚定 `ADMIN` 角色），**内核 0 引用插件权限码**；
  业务权限一律在**路由层** `api[].permission` 由 `RequestHandler` 统一校验（处理器不写 `@PreAuthorize`）。
  权限码「声明」与「使用」必须对齐，否则接口对所有人（含管理员）回 1003 —— compliance 自查（原 Python `audit_permissions` 已下线，T-20 切片 2）。
- **宿主-插件解耦**：宿主用 SPI 声明扩展点（如 `UserAuthorities` / `AuditRecorder` / `ExecutionDispatch` /
  `ProjectLookup`）+ 默认空实现，插件提供实现，宿主用 `ObjectProvider` 收集（唯一制）或遍历（可叠加）。
  跨插件 `requires` 在装载时校验（含传递依赖与版本约束 `requiresVersions`）；循环依赖改由宿主 SPI 打破。
- **安装安全**：zip 解压防 Zip Slip（前缀比较**必须带路径分隔符**）；插件 id 先校验（`[a-zA-Z0-9_-]+`）再拼路径。

关联：[[hermitix-orbit-data-stack]]、[[hermitix-orbit-two-layer-roles]]、[[hermitix-orbit-build-env]]。
