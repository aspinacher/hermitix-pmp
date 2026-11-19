package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * {@link LayoutRoutes} 处理器层用例的**共用夹具**：真 SQLite + 真内核 SQL 目录 + 真
 * {@link PluginRegistry} + 真 {@link Router}。
 *
 * <p>为什么抽出来：布局路由的用例分两族——**清单 / 生效侧**（菜单合并、端维度回落链）与
 * **方案侧**（建改删激活复制、读权限、编排内容取值）。两族共用同一套库与造数助手，
 * 合在一个文件里超 500 行（合规自查 S-210），故把夹具放这里，各测试类只写自己那一族。</p>
 *
 * <p>三条约定：① **真库真 SQL**——不 mock（SQL 拼错、列名写错，正是这套夹具要钉出来的东西）；
 * ② **库文件落在 `target/` 下**（本地产物目录，随手可清），不往系统临时目录写；
 * ③ **SQL 目录按需装载**——目录是**全局静态状态**，别的测试类可能已装载过、也可能刚被清空，
 * 故先看 key 在不在，不在才装——否则会撞「SQL key 重复」。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class LayoutRoutesTestBase {

    Database database;
    DataAccess db;
    PluginRegistry plugins;
    LayoutStore store;
    Router router;

    @BeforeAll
    void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.layoutScheme.byId")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = Path.of("target", "layout-tests", getClass().getSimpleName()).toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("layout.db");
        Files.deleteIfExists(file);
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + file.toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        plugins = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        store = new LayoutStore(database);
        router = new Router();
        routes().register(router);
    }

    @AfterAll
    void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        plugins.clear();
        db.execute("delete from sys_layout_scheme");
    }

    LayoutRoutes routes() {
        return new LayoutRoutes(store, plugins, db);
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    long idOf(String code) {
        return ((Number) store.byCode(code).get("id")).longValue();
    }

    static PluginLoader.LoadedPlugin plugin(String id, List<Map<String, Object>> menus,
                                            List<Map<String, Object>> routes) {
        PluginManifest manifest = new PluginManifest();
        manifest.id = id;
        manifest.menus = menus == null ? List.of() : new ArrayList<>(menus);
        if (routes != null && !routes.isEmpty()) {
            Map<String, Object> frontend = new LinkedHashMap<>();
            frontend.put("routes", new ArrayList<>(routes));
            manifest.frontend = frontend;
        }
        PluginLoader.LoadedPlugin loaded = new PluginLoader.LoadedPlugin();
        loaded.manifest = manifest;
        return loaded;
    }

    /** 装一份原样的前端路由（{@code route()} 帮手会补 title，这里要控住省略的情形）。 */
    static PluginLoader.LoadedPlugin loadedPlugin(String id, List<Map<String, Object>> menus,
                                                  List<Map<String, Object>> routes) {
        PluginManifest manifest = new PluginManifest();
        manifest.id = id;
        manifest.menus = menus == null ? List.of() : new ArrayList<>(menus);
        Map<String, Object> frontend = new LinkedHashMap<>();
        frontend.put("routes", routes == null ? List.of() : new ArrayList<>(routes));
        manifest.frontend = frontend;
        PluginLoader.LoadedPlugin loaded = new PluginLoader.LoadedPlugin();
        loaded.manifest = manifest;
        return loaded;
    }

    static Map<String, Object> menu(String key, String title, String path, String parent) {
        Map<String, Object> menu = new LinkedHashMap<>();
        menu.put("key", key);
        menu.put("title", title);
        if (path != null) {
            menu.put("path", path);
        }
        if (parent != null) {
            menu.put("parent", parent);
        }
        return menu;
    }

    static Map<String, Object> route(String key, String path, String title, String icon, String permission) {
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("key", key);
        route.put("path", path);
        route.put("title", title);
        if (icon != null) {
            route.put("icon", icon);
        }
        if (permission != null) {
            route.put("permission", permission);
        }
        return route;
    }

    /** 造一个调用上下文；{@code userId}=null 表示未登录。 */
    ScriptContext user(Long userId, boolean admin) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        ctx.request = request;
        if (userId != null) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("userId", userId);
            user.put("username", "alice");
            if (admin) {
                user.put("roles", List.of("ADMIN"));
            }
            ctx.user = user;
        }
        return ctx;
    }

    @SuppressWarnings("unchecked")
    Object call(String method, String path, ScriptContext ctx,
                Map<String, String> params, Map<String, Object> body) {
        Map<String, Object> matched = router.match(method, path);
        assertNotNull(matched, "路由未命中：" + method + " " + path);
        ctx.request.method = method;
        ctx.request.path = path;
        if (params != null) {
            ctx.request.params.putAll(params);
        }
        if (body != null) {
            ctx.request.body = new LinkedHashMap<>(body);
        }
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    static Map<String, Object> byKey(List<Map<String, Object>> items, String key) {
        for (Map<String, Object> item : items) {
            if (key.equals(item.get("key"))) {
                return item;
            }
        }
        return null;
    }
}
