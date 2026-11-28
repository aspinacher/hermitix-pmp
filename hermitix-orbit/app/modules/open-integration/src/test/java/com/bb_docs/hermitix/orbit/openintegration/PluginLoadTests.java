package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.plugin.PluginRuntime;
import com.bb_docs.hermitix.orbit.router.Router;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * <b>整机装载集成测试</b>：用平台<b>真实的</b> {@link PluginRuntime} 装载本模块。
 *
 * <p>为什么要有这一条：单元测试直调处理器，绕过了「清单 → 路由 → 处理器类 → SQL 目录 → 建表」这条链，
 * 而这条链上的错（清单 JSON 写错、handler 类名拼错、SQL 目录没被扫到、迁移脚本没跑）
 * 在单元测试里全是绿的，装到平台上却是整个插件不生效。故这里让真运行时扫真目录。</p>
 *
 * <p><b>装的是本模块自己的目录</b>（{@code app/modules/open-integration} 的副本），不是手写的假清单——
 * 手写副本就变成「测的是假的、装的是真的」。副本放在 {@code target/} 下（本地产物目录）。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class PluginLoadTests {

    /** 本模块目录（相对仓库根）。 */
    private static final Path MODULE_DIR = Path.of("app/modules/open-integration");

    private static Database database;
    private static Router router;
    private static PluginRegistry registry;

    @BeforeAll
    static void loadThroughRealRuntime() throws Exception {
        Path root = Path.of("target", "test-tmp", "open-integration-load").toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("load.db");
        // H2 嵌入式模式的真实库文件是 <路径>.mv.db，连附属文件一并删（否则旧表结构会被沿用）
        OpenTestBase.deleteDatabaseFiles(file);

        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + file.toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"),
                StandardCharsets.UTF_8));

        // 插件根目录只放本模块一个目录：运行时扫的是目录里的每个子目录
        Path pluginRoot = root.resolve("plugins");
        Files.createDirectories(pluginRoot);
        copyTree(MODULE_DIR, pluginRoot.resolve("open-integration"));

        registry = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        router = new Router();
        // 平台真实运行时：扫目录 → 读清单 → 执行自带迁移 → 载 SQL 目录 → 注册路由
        new PluginRuntime(router, database, new PluginLoader(new ObjectMapper()), registry,
                "mysql", pluginRoot.toFile()).start();
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 插件被装载：清单被读到、处理器被实例化（类名拼错 ⇒ 整个插件不装载）。 */
    @Test
    void pluginIsLoadedWithAllHandlersInstantiated() {
        assertEquals(1, registry.all().size(), "只应装载本模块一个插件");
        var plugin = registry.all().get(0);
        assertEquals("open-integration", plugin.manifest.id);
        assertEquals("开放集成", plugin.manifest.name);
        // 清单的 api[] 每条都要能实例化（错类名会让装载直接失败）
        assertEquals(14, plugin.manifest.api.size(), "清单声明 14 条接口");
    }

    /** 14 条路由都注册上了，且带上了清单里声明的权限码。 */
    @Test
    void allRoutesAreRegisteredWithPermissions() {
        List<String> expected = List.of(
                "GET /api/v1/open/api-keys",
                "POST /api/v1/open/api-keys",
                "DELETE /api/v1/open/api-keys/{id}",
                "GET /api/v1/open/webhooks",
                "POST /api/v1/open/webhooks",
                "PUT /api/v1/open/webhooks/{id}",
                "DELETE /api/v1/open/webhooks/{id}",
                "GET /api/v1/open/webhooks/{id}/deliveries",
                "GET /api/v1/open/connectors",
                "POST /api/v1/open/connectors",
                "PUT /api/v1/open/connectors/{id}",
                "DELETE /api/v1/open/connectors/{id}",
                "POST /api/v1/open/connectors/{id}/test",
                "GET /api/v1/open/event-schemas");

        for (String route : expected) {
            String[] parts = route.split(" ", 2);
            Map<String, Object> matched = router.match(parts[0], parts[1]);
            assertNotNull(matched, "路由已注册：" + route);
            assertNotNull(matched.get("handler"), "路由带处理器：" + route);
            assertNotNull(matched.get("permission"), "路由带权限码：" + route);
        }
    }

    /** 自带迁移被执行：四张表都在。 */
    @Test
    void ownMigrationCreatedTheFourTables() {
        for (String table : List.of("m05_api_key", "m05_webhook_subscription",
                "m05_webhook_delivery", "m05_connector")) {
            assertTrue(tableExists(table), "表已建：" + table);
        }
    }

    /** SQL 目录被扫到：ctx.sql("open.*") 取得到语句。 */
    @Test
    void sqlCatalogIsLoaded() {
        assertTrue(SqlCatalog.keys().contains("open.apiKey.list"), "SQL 目录已载入");
        assertTrue(SqlCatalog.sql("open.apiKey.list").contains("m05_api_key"));
    }

    /** 菜单挂上了，且权限码是清单里声明的那个。 */
    @Test
    void menuIsRegisteredUnderSettings() {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("roles", List.of("ADMIN"));
        user.put("permissions", List.of("open:view"));

        Map<String, Object> mine = null;
        for (Map<String, Object> menu : registry.menusFor(user)) {
            if ("open-integration".equals(menu.get("key"))) {
                mine = menu;
            }
        }
        assertNotNull(mine, "菜单已注册");
        assertEquals("open:view", mine.get("permission"));
        assertEquals("settings", mine.get("parent"));
        assertEquals("/settings/integration", mine.get("path"));
    }

    /** 前端路由：三个 key 逐字在列（键错了前端注册不上，页面直接 404）。 */
    @Test
    void frontendRoutesCarryTheContractKeys() {
        List<String> keys = new java.util.ArrayList<>();
        for (Map<String, Object> frontend : registry.frontendsFor(adminUser())) {
            Object routes = frontend.get("routes");
            if (routes instanceof List<?> list) {
                for (Object route : list) {
                    if (route instanceof Map<?, ?> map) {
                        keys.add(String.valueOf(map.get("key")));
                    }
                }
            }
        }
        assertEquals(List.of("open.clients", "open.webhooks", "open.connectors"), keys);
    }

    // ── 辅助 ──────────────────────────────────────────────────────────

    private static Map<String, Object> adminUser() {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("roles", List.of("ADMIN"));
        user.put("permissions", List.of());
        return user;
    }

    /** 表是否存在（走 information_schema，与内核 PluginRuntimeTests 同口径）。 */
    private static boolean tableExists(String table) {
        Map<String, Object> row = database.queryOne(
                "select count(1) as c from information_schema.tables where table_name = ?", List.of(table));
        return row != null && ((Number) row.get("c")).intValue() > 0;
    }

    /** 复制目录树（跳过构建产物与测试源码——它们不是插件运行时的一部分）。 */
    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path source : paths.sorted().toList()) {
                Path relative = from.relativize(source);
                String name = relative.toString();
                if (name.startsWith("target" + java.io.File.separator) || name.startsWith("src" + java.io.File.separator)
                        || name.equals("src") || name.equals("target")) {
                    continue;
                }
                Path target = to.resolve(relative);
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
