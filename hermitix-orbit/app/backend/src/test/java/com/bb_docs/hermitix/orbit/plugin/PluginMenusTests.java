package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件导航 {@link PluginMenus}：真 SQLite（内核 schema 的 `sys_menu_config`）+ 真 SQL 目录 + 真清单解析。
 *
 * <p>钉四件事：平台级**覆盖**要生效（改名 / 换序 / 隐藏）——**被隐藏的在导航里不下发、配置页仍能看到**；
 * 菜单 / 前端路由都**按调用者权限过滤**，ADMIN 全量；**父菜单的子项全被过滤掉时，父菜单也一并消失**
 * （否则点进去是空页）；清单没声明前端路由的插件不出现在路由列表里。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PluginMenusTests {

    private static Database database;
    private static MenuConfigStore menuStore;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.menuConfig.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-menus-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("kernel.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        menuStore = new MenuConfigStore(database);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        database.execute("delete from sys_menu_config");
    }

    @Test
    void menusApplyOverridesAndHideHidden(@TempDir Path dir) throws Exception {
        override("ops.a", "甲改", 5, 1);
        override("ops.c", null, null, 0);

        List<Map<String, Object>> menus = menuStoreList(menuStore, load(dir, THREE_MENUS));

        List<String> keys = menus.stream().map(m -> String.valueOf(m.get("key"))).toList();
        assertEquals(List.of("ops.a", "ops.b"), keys, "被隐藏的 ops.c 不下发；覆盖改序后 ops.a 在前");
        Map<String, Object> a = menus.get(0);
        assertEquals("甲改", a.get("title"), "平台级改名生效");
        assertEquals(Boolean.TRUE, a.get("visible"));
        for (Map<String, Object> menu : menus) {
            assertTrue(menu.containsKey("visible"), "每项都带 visible");
        }
    }

    @Test
    void menuConfigKeepsHiddenForEditing(@TempDir Path dir) throws Exception {
        override("ops.c", null, null, 0);

        List<Map<String, Object>> all = PluginMenus.menuConfig(List.of(load(dir, THREE_MENUS)), menuStore);
        List<String> keys = all.stream().map(m -> String.valueOf(m.get("key"))).toList();
        assertTrue(keys.contains("ops.c"), "配置页要能看到被隐藏的项才能改回来");
        Map<String, Object> c = all.stream().filter(m -> "ops.c".equals(m.get("key"))).findFirst().orElseThrow();
        assertEquals(Boolean.FALSE, c.get("visible"));
    }

    @Test
    void menusForFiltersByPermission(@TempDir Path dir) throws Exception {
        PluginLoader.LoadedPlugin plugin = load(dir, THREE_MENUS);

        List<Map<String, Object>> none = PluginMenus.menusFor(List.of(plugin), menuStore, user(List.of(), List.of()));
        assertEquals(List.of("ops.b"), keys(none), "无权限只留不要权限码的");

        List<Map<String, Object>> granted = PluginMenus.menusFor(List.of(plugin), menuStore,
                user(List.of(), List.of("ops:view")));
        assertEquals(List.of("ops.b", "ops.a", "ops.c"), keys(granted), "有序（按 order）");

        List<Map<String, Object>> admin = PluginMenus.menusFor(List.of(plugin), menuStore, user(List.of("ADMIN"), List.of()));
        assertEquals(List.of("ops.b", "ops.a", "ops.c"), keys(admin), "ADMIN 全量（ops.c 仍被覆盖隐藏）");
    }

    @Test
    void filterDropsParentWhenAllChildrenFilteredOut(@TempDir Path dir) throws Exception {
        PluginLoader.LoadedPlugin plugin = load(dir, PARENT_CHILD);

        assertEquals(0, PluginMenus.menusFor(List.of(plugin), menuStore, user(List.of(), List.of())).size(),
                "子项无权 → 父菜单也消失，不留空壳");
        List<Map<String, Object>> withChild = PluginMenus.menusFor(List.of(plugin), menuStore,
                user(List.of(), List.of("y:view")));
        assertEquals(1, withChild.size());
        assertEquals(1, ((List<?>) withChild.get(0).get("children")).size(), "有权时子项保留");
    }

    @Test
    void frontendsFilterRoutesAndSkipPluginsWithoutRoutes(@TempDir Path dir) throws Exception {
        PluginLoader.LoadedPlugin withRoutes = load(dir, FRONTEND);
        PluginLoader.LoadedPlugin noRoutes = load(dir, THREE_MENUS);

        List<Map<String, Object>> frontends = PluginMenus.frontends(List.of(withRoutes, noRoutes));
        assertEquals(1, frontends.size(), "没声明前端路由的插件不出现");
        assertEquals("ops", frontends.get(0).get("id"));
        assertEquals("运营", frontends.get(0).get("name"));
        assertEquals("ops", frontends.get(0).get("resourceDomain"));
        assertEquals(2, ((List<?>) frontends.get(0).get("routes")).size());

        List<Map<String, Object>> filtered = PluginMenus.frontendsFor(List.of(withRoutes),
                user(List.of(), List.of()));
        assertEquals(1, filtered.size());
        assertEquals("ops", filtered.get(0).get("resourceDomain"), "resourceDomain 透传");
        assertEquals(1, ((List<?>) filtered.get(0).get("routes")).size(), "无权限的路由被剔除");

        List<Map<String, Object>> admin = PluginMenus.frontendsFor(List.of(withRoutes), user(List.of("ADMIN"), List.of()));
        assertEquals(2, ((List<?>) admin.get(0).get("routes")).size(), "ADMIN 全量");
        assertFalse(PluginMenus.frontendsFor(List.of(noRoutes), user(List.of("ADMIN"), List.of())).size() > 0,
                "无路由插件过滤后仍为空");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static List<Map<String, Object>> menuStoreList(MenuConfigStore store, PluginLoader.LoadedPlugin plugin) {
        return PluginMenus.menus(List.of(plugin), store);
    }

    private static List<String> keys(List<Map<String, Object>> menus) {
        return menus.stream().map(m -> String.valueOf(m.get("key"))).toList();
    }

    private static Map<String, Object> user(List<String> roles, List<String> permissions) {
        Map<String, Object> user = new java.util.LinkedHashMap<>();
        user.put("roles", roles);
        user.put("permissions", permissions);
        return user;
    }

    private static void override(String key, String title, Integer orderIndex, int visible) {
        database.execute("insert into sys_menu_config (menu_key, title, icon, order_index, visible)"
                + " values (?, ?, ?, ?, ?)", java.util.Arrays.asList(key, title, "Icon", orderIndex, visible));
    }

    private static PluginLoader.LoadedPlugin load(Path dir, String manifestJson) throws Exception {
        ObjectMapper json = new ObjectMapper();
        PluginLoader loader = new PluginLoader(json);
        File pluginDir = Files.createDirectories(dir.resolve("p" + System.nanoTime())).toFile();
        Files.writeString(pluginDir.toPath().resolve("plugin.json"), manifestJson, StandardCharsets.UTF_8);
        return loader.load(pluginDir, loader.readManifest(pluginDir));
    }

    private static final String THREE_MENUS = """
            {
              "id": "ops",
              "name": "运营",
              "menus": [
                {"key": "ops.a", "title": "甲", "order": 20, "permission": "ops:view"},
                {"key": "ops.b", "title": "乙", "order": 10},
                {"key": "ops.c", "title": "丙", "order": 30, "permission": "ops:view"}
              ]
            }
            """;

    private static final String PARENT_CHILD = """
            {
              "id": "ops",
              "name": "运营",
              "menus": [
                {"key": "p", "title": "父", "order": 1,
                 "children": [{"key": "c", "title": "子", "permission": "y:view"}]}
              ]
            }
            """;

    private static final String FRONTEND = """
            {
              "id": "ops",
              "name": "运营",
              "resourceDomain": "ops",
              "frontend": {"routes": [
                {"key": "r1", "path": "/a", "permission": "ops:view"},
                {"key": "r2", "path": "/b"}
              ]}
            }
            """;
}
