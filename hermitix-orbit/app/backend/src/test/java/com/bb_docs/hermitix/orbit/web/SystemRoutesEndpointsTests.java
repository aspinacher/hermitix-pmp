package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.ProjectConfigStore;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /api/v1/system/endpoints} 的契约（S-232 P1 分离部署）。
 *
 * <p>端点是<b>匿名可读</b>的：webhook 地址在登录后的页面里就要拼给外部系统，且它下发的只有
 * 「按请求推导的后端基地址」与 sys_config 里的 {@code platform.frontendBase}，不含敏感数据。</p>
 *
 * @author aspinacher
 * @since 2026-11-13
 */
class SystemRoutesEndpointsTests {

    private static Database database;
    private static DataAccess db;
    private static Router router;
    private static SystemConfigStore configStore;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("system-endpoints-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.version = "9.9.9";
        config.databaseUrl = "jdbc:h2:" + root.resolve("endpoints.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        configStore = new SystemConfigStore(database);
        PluginRegistry plugins = new PluginRegistry(new SystemConfigStore(database),
                new MenuConfigStore(database), true);
        ScopedFileStores fileStore = new ScopedFileStores(config, new ProjectConfigStore(database),
                new LocalFileStore(root.resolve("uploads").toString()));

        router = new Router();
        new SystemRoutes(config, database, configStore, plugins, null, null, null,
                new NoopCache(), fileStore).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void endpointsAnonymousWithDefaults() {
        Map<String, Object> env = call("GET", "/api/v1/system/endpoints", plainCtx());
        assertEquals(0, code(env), "匿名可读");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        assertEquals("http://localhost", data.get("apiBase"),
                "无 X-Forwarded/Host 头时按推导兜底 localhost");
        assertEquals("", data.get("frontendBase"), "未配置 frontendBase → 空（同源）");
    }

    @Test
    void endpointsReflectsFrontendBaseFromConfig() {
        configStore.put("platform.frontendBase", "https://app.example.com");
        Map<String, Object> env = call("GET", "/api/v1/system/endpoints", plainCtx());
        assertEquals(0, code(env));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        assertEquals("https://app.example.com", data.get("frontendBase"), "frontendBase 来自 sys_config");
        assertTrue(String.valueOf(data.get("apiBase")).startsWith("http://"), "apiBase 按请求推导");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext plainCtx() {
        ScriptContext ctx = new ScriptContext(db);
        ctx.request = new ServerRequest();
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> call(String method, String path, ScriptContext ctx) {
        Map<String, Object> matched = router.match(method, path);
        assertTrue(matched != null, "路由未命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return (Map<String, Object>) ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    private static int code(Map<String, Object> envelope) {
        return ((Number) envelope.get("code")).intValue();
    }

    private static final class NoopCache implements CacheStore {
        @Override
        public String get(String key) {
            return null;
        }

        @Override
        public void put(String key, String value, long ttlSeconds) {
        }

        @Override
        public void evict(String key) {
        }

        @Override
        public String backend() {
            return "memory";
        }
    }
}
