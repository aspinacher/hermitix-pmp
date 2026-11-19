package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.server.OrbitServer;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * **黑盒冒烟的服务生命周期与 HTTP 工具**（`HermitixSmokeTests` 的支撑件）。
 *
 * <p>从这里抽出来的理由有两条：① 这些是**夹具与管道**、不是断言，混在用例类里让那个文件越过
 * 「单文件 ≤ 500 行」的合规上限；② 起停与请求工具和用例的阅读节奏不同，分开后用例类只剩「打接口 → 断言」。</p>
 *
 * <p><b>与 {@link ApiIntegrationBase} 的分工</b>（别把两者合并）：那个脚手架给 `ApiIntegration*`
 * 系列用——`boot()` 参数化、默认再建一套 `it-sys` / `pay`、帮助函数走 `send(method,path,body)` 且 `throws Exception`。
 * 本类专供冒烟——它要的夹具不同（**临时插件目录里放一个 demo 插件 jar + 一个插件包 zip**，验证两条装载路径），
 * 且断言风格是「信封取 code」。两者夹具不同、契约不同，硬合会互相将就，故各留一份。</p>
 *
 * @author aspinacher
 * @since 2026-10-21
 */
final class SmokeSupport {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static OrbitServer server;
    private static String base;
    private static HttpClient http;
    private static String databaseUrl;

    private SmokeSupport() {
    }

    /** 起服务（临时 h2 库 + 临时插件目录，内含 demo jar 与插件包 zip），并注册首个用户（管理员）。 */
    static void start() throws Exception {
        Path root = TestTemp.dir("hermitix-orbit-test");
        Path plugins = root.resolve("plugins");
        Files.createDirectories(plugins);
        TestPlugins.writeDemoPluginJar(plugins.resolve("demo.jar"));
        TestPlugins.writeZippedPlugin(plugins);

        PlatformConfig config = new PlatformConfig();
        config.port = 0;                 // 由系统分配空闲端口
        config.dialect = "mysql";
        // h2 文件库（MODE=MySQL）：用例要**另开一条连接**直接改库（见 databaseUrl()），用户口令显式给出
        databaseUrl = "jdbc:h2:" + root.resolve("test.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.databaseUrl = databaseUrl;
        config.pluginDir = plugins.toString();
        config.jwtSecret = "test-secret-test-secret-test-secret-32";

        server = HermitixApplication.start(config);
        base = "http://localhost:" + HermitixApplication.realPort(server);
        http = HttpClient.newHttpClient();

        // 无内置管理员：注册**第一个**用户即管理员——后续用例都以它登录
        HttpResponse<String> registered = post("/api/v1/auth/register",
                map("username", "admin", "password", "Admin@123456", "nickname", "平台管理员"));
        assertEquals(0, envelope(registered).get("code"), "首个用户注册应成功并成为管理员");
    }

    static void stop() throws Exception {
        if (server != null) {
            server.stop();
        }
    }

    /** 测试库的完整 JDBC URL——供需要**另开一条连接**直接改库的用例使用。 */
    static String databaseUrl() {
        return databaseUrl;
    }

    // ---------- 工具 ----------

    static String login() {
        HttpResponse<String> response = post("/api/v1/auth/login", map("username", "admin", "password", "Admin@123456"));
        return (String) data(response).get("accessToken");
    }

    static Map<String, Object> envelope(HttpResponse<String> response) {
        return JSON.readValue(response.body(), Map.class);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> data(HttpResponse<String> response) {
        return (Map<String, Object>) envelope(response).get("data");
    }

    static List<Object> dataList(HttpResponse<String> response) {
        return asList(envelope(response).get("data"));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    static boolean containsSlug(Object list, String slug) {
        return anyMatch(asList(list), item -> slug.equals(asMap(item).get("slug")));
    }

    static boolean anyMatch(List<Object> list, java.util.function.Predicate<Object> predicate) {
        for (Object item : list) {
            if (predicate.test(item)) {
                return true;
            }
        }
        return false;
    }

    static HttpResponse<String> get(String path) {
        return get(path, null);
    }

    static HttpResponse<String> get(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return send(builder.build());
    }

    static HttpResponse<String> post(String path, Map<String, Object> body) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build());
    }

    static HttpResponse<String> put(String path, Map<String, Object> body, String token) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .PUT(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build());
    }

    static HttpResponse<String> postJson(String path, Map<String, Object> body, String token) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build());
    }

    static HttpResponse<String> delete(String path, String token) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Authorization", "Bearer " + token)
                .DELETE().build());
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 建一个被测系统，返回其 id。 */
    static long createSystem(String token, String code) {
        HttpResponse<String> response = postJson("/api/v1/systems", map("name", code.toUpperCase(), "code", code), token);
        assertEquals(0, envelope(response).get("code"));
        return ((Number) data(response).get("id")).longValue();
    }

    /** 自助注册一个普通用户并返回其令牌（临时开启自助注册，用完还原）。 */
    static String registerOutsider(String username) {
        String adminToken = login();
        try {
            put("/api/v1/system/config", map("security.registration.enabled", "true"), adminToken);
            String token = (String) data(post("/api/v1/auth/register",
                    map("username", username, "password", "Secret@123"))).get("accessToken");
            assertNotNull(token);
            return token;
        } finally {
            put("/api/v1/system/config", map("security.registration.enabled", "false"), adminToken);
        }
    }

    /** 可空值安全的 map 构造（`Map.of` 不允许 null）。 */
    static Map<String, Object> map(Object... kv) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            result.put((String) kv[i], kv[i + 1]);
        }
        return result;
    }
}
