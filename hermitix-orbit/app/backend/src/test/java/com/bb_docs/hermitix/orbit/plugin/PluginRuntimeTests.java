package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.router.Router;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件运行时 {@link PluginRuntime}：对**真目录**跑完整的「扫描 → 装载 → 建表 → 载 SQL 目录 → 注册路由」。
 *
 * <p>钉的是平台的两条底线：**一个坏插件不拖垮平台**（清单缺建表脚本、路由写坏——只跳过它自己并记一条，
 * 其余照常）；**热加载可重复**（重复 {@code start()} 不重复登记，否则每点一次「重新扫描」就翻一倍）。
 * 另钉 SQL 目录的**方言分层**：别的方言的文件必须跳过、当前方言的覆盖共通文件，
 * 否则 MySQL 语法会把 SQLite 的语句顶掉。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PluginRuntimeTests {

    private static Database database;
    /** 目录插件的处理器类名（测试类路径上真实存在的 ApiHandler）。 */
    private static final String HANDLER = "com.bb_docs.hermitix.orbit.ops.OpsNodeHandler";

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-runtime-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("runtime.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 启停状态存在 `sys_config`（`plugin.<id>.enabled`）——不清理会悄悄影响后面的用例。 */
    @BeforeEach
    void resetEnabledState() {
        database.execute("delete from sys_config");
    }

    // ── 扫描与装载 ─────────────────────────────────────────────────────

    @Test
    void missingOrAbsentPluginRootIsSkippedSilently(@TempDir Path dir) {
        assertNull(start(null, registry()).match("GET", "/api/v1/demo/ping"), "根目录为 null：什么都不装，不抛错");
        assertNull(start(dir.resolve("nope").toFile(), registry()).match("GET", "/api/v1/demo/ping"),
                "根目录不存在：跳过");
    }

    @Test
    void loadsDirectoryPluginSchemaSqlAndRoutes(@TempDir Path root) throws Exception {
        Path plugin = plugin(root, "demo", """
                {
                  "id": "demo",
                  "api": [{"method": "GET", "path": "/api/v1/demo/ping", "handler": "%s",
                           "permission": "demo:view"}],
                  "schema": {"mysql": "db/schema-mysql.sql"}
                }
                """.formatted(HANDLER));
        write(plugin.resolve("db/schema-mysql.sql"), "create table demo_thing(id bigint not null auto_increment primary key);\n");
        write(plugin.resolve("sql/demo.sql"), "-- name: demo.hello\nselect 'hi';\n");

        Router router = start(root.toFile(), registry());

        assertTrue(tableExists("demo_thing"), "自带建表脚本已执行");
        assertEquals("select 'hi';", SqlCatalog.sql("demo.hello"), "SQL 目录已按插件 id 载入");
        Map<String, Object> route = router.match("GET", "/api/v1/demo/ping");
        assertNotNull(route, "路由已注册");
        assertEquals("demo:view", route.get("permission"), "权限码一并带上");
    }

    @Test
    void repeatedStartDoesNotDuplicatePlugins(@TempDir Path root) throws Exception {
        plugin(root, "demo", "{\"id\": \"demo\"}");

        PluginRegistry registry = registry();
        PluginRuntime runtime = newRuntime(new Router(), root.toFile(), registry);
        runtime.start();
        runtime.start();
        runtime.reload();

        assertEquals(1, registry.all().size(), "重扫先清空再登记，不会越扫越多（reload 就是再跑一次 start）");
    }

    @Test
    void dotPrefixedEntriesAreNotTreatedAsPlugins(@TempDir Path root) throws Exception {
        write(root.resolve(".work/ghost/plugin.json"), "{\"id\": \"ghost\"}");

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertTrue(registry.all().isEmpty(), "点开头的是运行时工作目录，不是插件");
    }

    @Test
    void invalidRouteEntryIsSkippedWithoutFailingTheRest(@TempDir Path root) throws Exception {
        plugin(root, "demo", """
                {
                  "id": "demo",
                  "api": [
                    {"method": "GET", "path": "/api/v1/demo/ok", "handler": "%s"},
                    {"method": "GET"},
                    {"path": "/api/v1/demo/no-method"},
                    {"method": "POST", "path": "/api/v1/demo/no-handler"}
                  ]
                }
                """.formatted(HANDLER));

        Router router = start(root.toFile(), registry());

        assertNotNull(router.match("GET", "/api/v1/demo/ok"), "合法路由照常注册");
        assertNull(router.match("POST", "/api/v1/demo/no-handler"), "缺 handler / script 的不注册");
    }

    @Test
    void declaredButMissingSchemaFileIsTolerated(@TempDir Path root) throws Exception {
        plugin(root, "demo", """
                {
                  "id": "demo",
                  "api": [{"method": "GET", "path": "/api/v1/demo/ping", "handler": "%s"}],
                  "schema": {"mysql": "db/does-not-exist.sql"}
                }
                """.formatted(HANDLER));

        Router router = start(root.toFile(), registry());

        assertNotNull(router.match("GET", "/api/v1/demo/ping"), "建表脚本不在也照常注册路由");
    }

    @Test
    void disabledPluginIsRegisteredButNotApplied(@TempDir Path root) throws Exception {
        Path plugin = plugin(root, "demo", """
                {
                  "id": "demo",
                  "api": [{"method": "GET", "path": "/api/v1/demo/ping", "handler": "%s"}],
                  "schema": {"mysql": "db/schema-mysql.sql"}
                }
                """.formatted(HANDLER));
        write(plugin.resolve("db/schema-mysql.sql"), "create table demo_thing(id bigint not null auto_increment primary key);\n");

        PluginRegistry registry = registry();
        registry.setEnabled("demo", false);
        Router router = start(root.toFile(), registry);

        assertEquals(1, registry.all().size(), "禁用的插件仍登记（配置页要能看到它）");
        assertNull(router.match("GET", "/api/v1/demo/ping"), "但接口不生效");
    }

    // ── SQL 目录的方言分层 ─────────────────────────────────────────────

    @Test
    void otherDialectFileIsSkipped(@TempDir Path root) throws Exception {
        Path plugin = plugin(root, "demo", "{\"id\": \"demo\"}");
        write(plugin.resolve("sql/demo.sql"), "-- name: demo.k\nselect 'common';\n");
        write(plugin.resolve("sql/demo-sqlite.sql"), "-- name: demo.k\nselect 'sqlite-only';\n");

        start(root.toFile(), registry());

        assertEquals("select 'common';", SqlCatalog.sql("demo.k"),
                "当前是 mysql，另一方言（sqlite）的文件必须整个跳过（否则会拿 SQLite 语法顶掉）");
    }

    @Test
    void currentDialectFileOverridesCommon(@TempDir Path root) throws Exception {
        Path plugin = plugin(root, "demo", "{\"id\": \"demo\"}");
        write(plugin.resolve("sql/demo.sql"), "-- name: demo.k\nselect 'common';\n");
        write(plugin.resolve("sql/demo-mysql.sql"), "-- name: demo.k\nselect 'mysql';\n");

        start(root.toFile(), registry());

        assertEquals("select 'mysql';", SqlCatalog.sql("demo.k"), "当前方言的文件后载、覆盖共通文件");
    }

    // ── zip 包 ─────────────────────────────────────────────────────────

    @Test
    void zipPackageIsExtractedAndLoaded(@TempDir Path root) throws Exception {
        writeZip(root.resolve("zipped.zip"), Map.of(
                "plugin.json", "{\"id\": \"zipped\", \"schema\": {\"mysql\": \"db/schema-mysql.sql\"}}",
                "db/schema-mysql.sql", "create table zipped_thing(id bigint not null auto_increment primary key);\n",
                "sql/zipped.sql", "-- name: zipped.k\nselect 'z';\n"));

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals("zipped", registry.all().get(0).manifest.id, "zip 包已解压并按内层清单装载");
        assertTrue(tableExists("zipped_thing"), "包内建表脚本已执行");
        assertEquals("select 'z';", SqlCatalog.sql("zipped.k"), "包内 SQL 目录已载入");
    }

    @Test
    void rescansReportsTrueForTheJavaRuntime(@TempDir Path root) {
        assertTrue(newRuntime(new Router(), root.toFile(), registry()).rescans(),
                "Java 分支重新扫盘能发现新插件，故为 true");
    }

    // ── jar 包（Java 插件）─────────────────────────────────────────────
    //
    // jar 包与 zip 包走**两条不同的路**：jar 走「独立 URLClassLoader + 从包内读条目」，
    // zip 走「解压成目录后当目录插件」。两条路的建表脚本与 SQL 目录来源不同，故分开钉。

    /** jar 包按 id 装载：清单从包内读、类从独立类加载器加载。 */
    @Test
    void jarPackageIsLoadedWithItsOwnClassLoader(@TempDir Path root) throws Exception {
        writeJar(root.resolve("jared.jar"), Map.of(
                "plugin.json", "{\"id\": \"jared\", \"version\": \"2.0.0\"}"));

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals(1, registry.all().size(), "jar 包已装载");
        PluginLoader.LoadedPlugin plugin = registry.all().get(0);
        assertEquals("jared", plugin.manifest.id, "按包内清单的 id 登记");
        assertNotNull(plugin.classLoader, "jar 插件有自己的类加载器");
        assertTrue(plugin.classLoader instanceof java.net.URLClassLoader,
                "jar 插件用 URLClassLoader（目录插件用应用类加载器）");
    }

    /** jar 包的清单**没有 id** 时回落文件名（去掉 .jar）——不许因缺 id 而整包丢掉。 */
    @Test
    void jarWithoutIdFallsBackToFileName(@TempDir Path root) throws Exception {
        writeJar(root.resolve("fallback.jar"), Map.of("plugin.json", "{\"version\": \"1.0.0\"}"));

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals(1, registry.all().size(), "缺 id 的包也照常装载");
        assertEquals("fallback", registry.all().get(0).manifest.id, "id 回落文件名（去掉 .jar）");
    }

    /** jar 包**没有 plugin.json** → 跳过它（记一条），其余插件照常。 */
    @Test
    void jarWithoutManifestIsSkipped(@TempDir Path root) throws Exception {
        writeJar(root.resolve("nomanifest.jar"), Map.of("readme.txt", "no manifest here"));
        plugin(root, "demo", "{\"id\": \"demo\"}");

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals(1, registry.all().size(), "只装了目录插件");
        assertEquals("demo", registry.all().get(0).manifest.id, "缺清单的 jar 被跳过，目录插件照常");
    }

    /** jar 包**不是合法 zip** → 跳过它，其余照常（一个坏包不拖垮平台）。 */
    @Test
    void corruptJarIsSkippedWithoutFailingTheRest(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("broken.jar"), "not-a-zip-at-all", StandardCharsets.UTF_8);
        plugin(root, "demo", "{\"id\": \"demo\"}");

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals(1, registry.all().size(), "坏包被跳过，其余照常");
        assertEquals("demo", registry.all().get(0).manifest.id, "目录插件不受坏包牵连");
    }

    /** jar 包的建表脚本**从包内读**（不经类加载器——否则内核同名资源会把它挡住）。 */
    @Test
    void jarSchemaScriptIsReadFromInsideTheArchive(@TempDir Path root) throws Exception {
        writeJar(root.resolve("withschema.jar"), Map.of(
                "plugin.json", "{\"id\": \"withschema\", \"schema\": {\"mysql\": \"db/schema-mysql.sql\"}}",
                "db/schema-mysql.sql", "create table withschema_thing(id bigint not null auto_increment primary key);\n"));

        newRuntime(new Router(), root.toFile(), registry()).start();

        assertTrue(tableExists("withschema_thing"), "包内建表脚本已执行");
    }

    /** jar 包声明的建表脚本**包内没有** → 跳过建表（记一条），插件本身仍装载。 */
    @Test
    void jarWithMissingSchemaEntryIsTolerated(@TempDir Path root) throws Exception {
        writeJar(root.resolve("noschema.jar"), Map.of(
                "plugin.json", "{\"id\": \"noschema\", \"schema\": {\"mysql\": \"db/schema-mysql.sql\"}}"));

        PluginRegistry registry = registry();
        newRuntime(new Router(), root.toFile(), registry).start();

        assertEquals(1, registry.all().size(), "包内缺建表脚本不影响插件登记");
        assertFalse(tableExists("noschema_thing"), "表没建出来（脚本不存在，跳过）");
    }

    /** jar 包的 SQL 目录**从包内读**，且**方言分层**照旧（别的方言的文件跳过）。 */
    @Test
    void jarSqlCatalogIsLoadedFromInsideTheArchive(@TempDir Path root) throws Exception {
        writeJar(root.resolve("withsql.jar"), Map.of(
                "plugin.json", "{\"id\": \"withsql\"}",
                "sql/withsql.sql", "-- name: withsql.k\nselect 'j';\n",
                "sql/withsql-sqlite.sql", "-- name: withsql.sqliteOnly\nselect 's';\n"));

        newRuntime(new Router(), root.toFile(), registry()).start();

        assertEquals("select 'j';", SqlCatalog.sql("withsql.k"), "包内 SQL 目录已载入");
        assertFalse(SqlCatalog.keys().contains("withsql.sqliteOnly"), "别的方言（sqlite）的文件在 mysql 下跳过");
    }

    /** 开了签名校验时，**未签名的 jar 也要被挡住**（否则绕过安装接口直接丢包就进去了）。 */
    @Test
    void unsignedJarIsRejectedWhenSignatureVerificationIsOn(@TempDir Path root) throws Exception {
        writeJar(root.resolve("unsigned.jar"), Map.of("plugin.json", "{\"id\": \"unsigned\"}"));
        plugin(root, "demo", "{\"id\": \"demo\"}");

        PluginRegistry registry = registry();
        // 用真生成的 Ed25519 公钥（内容对不上 → 验签失败 → 该包被跳过）
        PluginRuntime runtime = newRuntime(new Router(), root.toFile(), registry,
                new PluginSignatureVerifier(publicKeyBase64()));
        runtime.start();

        assertEquals(1, registry.all().size(), "未签名的 jar 被跳过，其余照常");
        assertEquals("demo", registry.all().get(0).manifest.id, "目录插件不受牵连");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static PluginRegistry registry() {
        return new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
    }

    private static PluginRuntime newRuntime(Router router, File pluginRoot, PluginRegistry registry) {
        return newRuntime(router, pluginRoot, registry, null);
    }

    /** 带签名校验器的运行时（{@code null}＝不校验）。 */
    private static PluginRuntime newRuntime(Router router, File pluginRoot, PluginRegistry registry,
                                           PluginSignatureVerifier signatures) {
        return new PluginRuntime(router, database, new PluginLoader(new ObjectMapper()), registry,
                "mysql", pluginRoot, signatures);   // 双轨：方言与测试库/生产一致（H2 MODE=MySQL）
    }

    /** 建运行时、跑一次 start()、返回其 Router。 */
    private static Router start(File pluginRoot, PluginRegistry registry) {
        Router router = new Router();
        newRuntime(router, pluginRoot, registry).start();
        return router;
    }

    /** 建一个目录插件（只写 plugin.json）并返回其目录。 */
    private static Path plugin(Path root, String id, String manifestJson) throws Exception {
        Path dir = root.resolve(id);
        Files.createDirectories(dir);
        write(dir.resolve("plugin.json"), manifestJson);
        return dir;
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void writeZip(Path target, Map<String, String> entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(target);
             ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    /**
     * 写一个 **jar**（就是 zip，扩展名是 {@code .jar}）——Java 插件包走
     * 「独立 URLClassLoader + 从包内读条目」这条路，与 zip 包的「解压成目录」不同。
     */
    private static void writeJar(Path target, Map<String, String> entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(target);
             ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    /** 真生成一对 Ed25519 密钥，返回**公钥**的 Base64（验签器只收公钥）。 */
    private static String publicKeyBase64() throws Exception {
        java.security.KeyPair pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        return java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static boolean tableExists(String name) {
        // H2/MySQL 通用：查 information_schema（原 sqlite_master 是 SQLite 专有目录表）。
        // H2 的 table_schema 是 public（DATABASE_TO_LOWER 下小写），MySQL 的是库名——两个都要认
        Map<String, Object> row = database.queryOne(
                "select count(1) as c from information_schema.tables where (table_schema = database() or table_schema = 'public') and table_name = ?",
                List.of(name));
        return ((Number) row.get("c")).intValue() > 0;
    }
}
