package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.ProjectConfigStore;
import com.bb_docs.hermitix.orbit.data.Reloadable;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `PUT /api/v1/system/config` 的**写路径契约**（L1：它与外部凭据、事故复盘直接相关）。
 *
 * <p>钉住两条**由事故换来的**不变式：</p>
 * <ol>
 *   <li><b>敏感键形状自检，拒写而非降级</b>（S-170）：`storage.s3.*` / `notify.smtp.*` / `perf.sink.*`
 *       要填**外部系统**的凭据；填成平台内置管理员名或本平台已有登录名 → 1001 且**值不落库**
 *       （降级＝只 warn 等于事故原样重演）。`env:名字` 指针与空值合法放行。</li>
 *   <li><b>后端重建失败要回滚本次写入</b>：缓存 / 文件存储按新配置重建失败时，错值**不能留在库里**
 *       （「值已落库、下次 reload 照旧用它」正是事故形态），故回写原值并报 1001。</li>
 * </ol>
 *
 * <p>不用真 Redis / S3：造一个 `reload()` 会抛的假 {@link CacheStore}（兼实现 {@link Reloadable}）
 * 即可让「拒绝」分支跑起来；`if (!rejected)` 短路后不必真建文件存储。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class SystemRoutesConfigTests {

    private static Database database;
    private static DataAccess db;
    private static Router router;
    private static SystemConfigStore configStore;
    private static FakeCache cache;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("system-config-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.version = "9.9.9";
        config.databaseUrl = "jdbc:h2:" + root.resolve("config.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        configStore = new SystemConfigStore(database);
        cache = new FakeCache();
        PluginRegistry plugins = new PluginRegistry(new SystemConfigStore(database),
                new MenuConfigStore(database), true);
        ScopedFileStores fileStore = new ScopedFileStores(config, new ProjectConfigStore(database),
                new LocalFileStore(root.resolve("uploads").toString()));

        router = new Router();
        // installer / market / runtime 给 null（能力面里会显示「没有这能力」，注册期不 deref）
        new SystemRoutes(config, database, configStore, plugins, null, null, null, cache, fileStore)
                .register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void reset() {
        db.execute("delete from sys_config");
        db.execute("delete from sys_user");
        cache.fail = false;
    }

    // ── 敏感键自检（S-170） ─────────────────────────────────────────────

    @Test
    void rejectsSensitiveKeyFilledWithBuiltinAdminName() {
        Map<String, Object> env = call("PUT", "/api/v1/system/config",
                adminCtx(Map.of("notify.smtp.username", "admin")));
        assertEquals(1001, code(env), "把外部凭据填成平台登录名 → 1001");
        assertTrue(String.valueOf(env.get("message")).contains("配置未保存"), "报错要说清是没保存：" + env);
        assertNull(configStore.get("notify.smtp.username"), "拒写而非降级——值不得进库");
    }

    @Test
    void rejectsSensitiveKeyFilledWithExistingLoginName() {
        db.execute("insert into sys_user (username, password, enabled) values ('alice', 'x', 1)",
                List.of());
        assertEquals(1001, code(call("PUT", "/api/v1/system/config",
                adminCtx(Map.of("storage.s3.secretKey", "Alice")))), "填成本平台已有登录名（大小写不敏感）→ 1001");
        assertNull(configStore.get("storage.s3.secretKey"));
    }

    @Test
    void allowsEnvPointerAndBlankAndNonSensitiveKeys() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("perf.sink.secret", "env:INFLUX_TOKEN");   // 口令外置指针：明文不进库 → 放行
        body.put("notify.smtp.password", "");               // 空 = 清除该项 → 放行
        body.put("system.name", "Hermitix 演示");            // 非敏感键照常

        assertEquals(0, code(call("PUT", "/api/v1/system/config", adminCtx(body))), "合法写入应成功");
        assertEquals("env:INFLUX_TOKEN", configStore.get("perf.sink.secret"));
        assertEquals("Hermitix 演示", configStore.get("system.name"));
    }

    // ── 后端重建失败 → 回滚 ─────────────────────────────────────────────

    @Test
    void rollsBackWhenCacheReloadFails() {
        configStore.put("system.name", "旧名");
        cache.fail = true;   // 缓存按新配置重建失败

        Map<String, Object> env = call("PUT", "/api/v1/system/config",
                adminCtx(Map.of("system.name", "新名")));
        assertEquals(1001, code(env), "后端重建失败 → 1001");
        assertTrue(String.valueOf(env.get("message")).contains("已还原为原值"),
                "要说明已回滚，否则运维以为值留在库里：" + env);
        assertEquals("旧名", configStore.get("system.name"),
                "错值不得留在库里（事故形态正是「值已落库、下次 reload 照旧用它」）");
    }

    @Test
    void appliesConfigWhenReloadSucceeds() {
        assertEquals(0, code(call("PUT", "/api/v1/system/config",
                adminCtx(Map.of("system.name", "新名")))));
        assertEquals("新名", configStore.get("system.name"), "重建成功 → 值生效");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 假缓存：可切换 `reload()` 是否失败（等价于 Redis 连不上）。 */
    private static final class FakeCache implements CacheStore, Reloadable {
        boolean fail;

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

        @Override
        public void reload() {
            if (fail) {
                throw new IllegalStateException("redis 连不上");
            }
        }
    }

    private static ScriptContext adminCtx(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.body.putAll(body);
        ctx.request = request;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 1L);
        user.put("username", "administrator");
        user.put("roles", List.of("ADMIN"));
        ctx.user = user;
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
}
