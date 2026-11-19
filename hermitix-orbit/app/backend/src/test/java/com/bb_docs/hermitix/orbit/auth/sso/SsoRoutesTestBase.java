package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.data.LoginProviderStore;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.JwtService;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SsoRoutes} 处理器层测试的**共用夹具**：真 SQLite + 真内核 SQL 目录 + 真 {@link Router}。
 *
 * <p>为什么抽出来：SSO 的用例分两族——**管理端**（登录方式的增删改查 / 密钥掩码 / 配置自检）与
 * **公开端**（providers / authorize / callback / saml / ldap）。两族共用同一套库、同一套路由、
 * 同一批造数助手，各自写一遍就重复两百行。故把夹具放这里，各测试类只写自己那一族。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
abstract class SsoRoutesTestBase {

    static final String SECRET = "0123456789abcdef0123456789abcdef";

    static Database database;
    static DataAccess db;
    static Router router;
    static JwtService jwt;

    @BeforeAll
    static void openDatabase() throws Exception {
        SqlCatalog.clear();
        SqlCatalog.loadText("kernel", Files.readString(
                Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));

        Path root = Path.of("target", "sso-tests").toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("sso.db");
        Files.deleteIfExists(file);
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + file.toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.jwtSecret = SECRET;
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        jwt = new JwtService(SECRET, 3600);
        router = new Router();
        new SsoRoutes(jwt, config, new LoginProviderStore(database)).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void cleanTables() {
        // 回调 / 凭据流的用例会落本地账号与身份链接，逐例清干净，免用例之间互相看见
        db.execute("delete from sys_user_totp");
        db.execute("delete from sys_user_identity");
        db.execute("delete from sys_user");
        db.execute("delete from sys_login_provider");
    }

    // ── 上下文 ──────────────────────────────────────────────────────────

    /** 匿名上下文（公开端点）。 */
    static ScriptContext anon() {
        return anon(null);
    }

    static ScriptContext anon(Map<String, Object> body) {
        ScriptContext ctx = base();
        ctx.user = null;
        if (body != null) {
            ctx.request.body.putAll(body);
        }
        return ctx;
    }

    /** 管理员上下文（管理端点）。 */
    static ScriptContext admin() {
        return admin(null);
    }

    static ScriptContext admin(Map<String, Object> body) {
        ScriptContext ctx = base();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "root");
        user.put("roles", List.of(Authenticator.ADMIN_ROLE));
        ctx.user = user;
        if (body != null) {
            ctx.request.body.putAll(body);
        }
        return ctx;
    }

    /** 已登录但非管理员。 */
    static ScriptContext nonAdmin() {
        ScriptContext ctx = base();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "bob");
        user.put("roles", List.of("USER"));
        ctx.user = user;
        return ctx;
    }

    static ScriptContext base() {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.headers.put("host", "sp.example.com");
        ctx.request = request;
        return ctx;
    }

    // ── 调路由 ──────────────────────────────────────────────────────────

    /** 按方法 + 路径匹配到处理器并调用，路径变量从 query 里取（模拟路由解出的 {id}）。 */
    static Object call(String method, String path, ScriptContext ctx) {
        return call(method, path, ctx, Map.of());
    }

    static Object call(String method, String path, ScriptContext ctx, Map<String, String> pathVars) {
        for (Map.Entry<String, String> e : pathVars.entrySet()) {
            ctx.request.params.putIfAbsent(e.getKey(), e.getValue());
        }
        return dispatch(method, path, ctx, pathVars);
    }

    @SuppressWarnings("unchecked")
    private static Object dispatch(String method, String path, ScriptContext ctx, Map<String, String> pathVars) {
        Map<String, Object> matched = router.match(method, path);
        assertTrue(matched != null, "路由未命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    /** 公开直调（返回 RawResponse 的重定向端点）。 */
    static Object callRaw(String method, String path, ScriptContext ctx, Map<String, String> pathVars) {
        return call(method, path, ctx, pathVars);
    }

    // ── 断言助手 ────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    static int code(Object raw) {
        return ((Number) env(raw).get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    // ── 造数 ────────────────────────────────────────────────────────────

    static long count(String sql, List<Object> params) {
        Object c = db.one(sql, params).values().iterator().next();
        return ((Number) c).longValue();
    }

    static long count(String sql) {
        return count(sql, List.of());
    }

    /** 直接插一条登录方式，返回 id（测试造数据用，不走处理器）。 */
    static long seed(String type, String name, int enabled, String clientSecret, String samlCert) {
        return db.insert("insert into sys_login_provider (type, name, enabled, order_index, client_secret, " +
                        "saml_idp_cert, auto_create, create_time, update_time, is_deleted) " +
                        "values (?, ?, ?, 0, ?, ?, 1, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                new ArrayList<>(java.util.Arrays.asList(type, name, enabled, clientSecret, samlCert)));
    }

    /** 造一条配置齐全的 OIDC 方式，返回 id。 */
    static long seedFullOidc() {
        Map<String, Object> env = env(call("POST", "/api/v1/login-providers", admin(Map.of(
                "type", "OIDC", "name", "齐全", "clientId", "cid", "clientSecret", "cs",
                "authorizeUrl", "https://idp/authorize", "tokenUrl", "https://idp/token",
                "userinfoUrl", "https://idp/userinfo"))));
        return ((Number) ((Map<?, ?>) env.get("data")).get("id")).longValue();
    }

    static String secret(long id) {
        return (String) db.one("select client_secret from sys_login_provider where id = ?", List.of(id)).get("client_secret");
    }
}
