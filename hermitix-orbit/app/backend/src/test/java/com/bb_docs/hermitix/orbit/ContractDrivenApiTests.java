package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.server.OrbitServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **契约驱动**功能测试：以 `docs/06_接口参考/openapi.json`（运行时路由表导出的 OpenAPI 3）为**入参**，
 * 把**每一个操作**都打一遍——
 *
 * <ul>
 *   <li>受保护的操作**不带令牌** → 必须 401（认证分支）；</li>
 *   <li>管理员令牌 → 打进去（覆盖处理器 + 项目解析 + 校验分支），**任何操作不得 500**；</li>
 *   <li>**无权限用户**令牌 → 打进去（覆盖 403 权限分支），同样不得 500。</li>
 * </ul>
 *
 * <p>契约即入参、实现即文档：路由一改，这份测试自动跟着覆盖新端点——是冲覆盖率与回归安全的主手段。
 * 只读 `docs/06_接口参考/openapi.json`，不改实现。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class ContractDrivenApiTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static OrbitServer server;
    private static String base;
    private static HttpClient http;
    private static String adminToken;
    private static String noPermToken;
    /** 打平后的操作清单：`{method, path, anonymous}`。 */
    private static final List<Map<String, Object>> OPERATIONS = new ArrayList<>();

    @BeforeAll
    static void startServer() throws Exception {
        PlatformConfig config = new PlatformConfig();
        config.port = 0;
        config.dialect = "mysql";
        Path root = TestTemp.dir("hermitix-orbit-contract");
        config.databaseUrl = "jdbc:h2:" + root.resolve("c.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.pluginDir = Path.of("app/modules").toAbsolutePath().toString();
        config.jwtSecret = "test-secret-test-secret-test-secret-32";
        server = HermitixApplication.start(config);
        base = "http://localhost:" + HermitixApplication.realPort(server);
        http = HttpClient.newHttpClient();

        call("POST", "/api/v1/auth/register", null,
                map("username", "admin", "password", "Admin@123456", "nickname", "管理员"));
        adminToken = tokenOf("admin", "Admin@123456");

        // 一个**无任何权限**的用户（自定义角色未在任何 roleGrants 里 → 无权限点）
        call("POST", "/api/v1/roles", adminToken, map("code", "NO_PERMS", "name", "无权限"));
        call("POST", "/api/v1/users", adminToken,
                map("username", "noperm", "password", "No@123456", "nickname", "无权限用户", "roles", List.of("NO_PERMS")));
        noPermToken = tokenOf("noperm", "No@123456");

        loadContract();
    }

    @AfterAll
    static void stopServer() throws Exception {
        if (server != null) {
            server.stop();
        }
    }

    /** 读取导出的 OpenAPI 契约，打平成操作清单。 */
    @SuppressWarnings("unchecked")
    private static void loadContract() throws Exception {
        Map<String, Object> doc = (Map<String, Object>) JSON.readValue(
                Files.readString(Path.of("docs/06_接口参考/openapi.json")), Map.class);
        Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
        for (Map.Entry<String, Object> entry : paths.entrySet()) {
            Map<String, Object> byMethod = (Map<String, Object>) entry.getValue();
            for (Map.Entry<String, Object> method : byMethod.entrySet()) {
                Map<String, Object> operation = (Map<String, Object>) method.getValue();
                List<?> security = (List<?>) operation.getOrDefault("security", List.of());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("method", method.getKey().toUpperCase());
                item.put("path", entry.getKey());
                item.put("anonymous", security.isEmpty());
                OPERATIONS.add(item);
            }
        }
    }

    // ───────────────────────── 用例 ─────────────────────────

    @Test
    void contractCoversTheApiSurface() {
        assertTrue(OPERATIONS.size() >= 300, "契约应覆盖大部分接口面，实际 " + OPERATIONS.size());
    }

    @Test
    void protectedOperationsRejectMissingToken() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (Map<String, Object> operation : OPERATIONS) {
            if (Boolean.TRUE.equals(operation.get("anonymous"))) {
                continue;
            }
            HttpResponse<String> response = call((String) operation.get("method"),
                    concretePath((String) operation.get("path")), null, null);
            if (response.statusCode() != 401) {
                wrong.add(operation.get("method") + " " + operation.get("path") + " -> " + response.statusCode());
            }
        }
        assertTrue(wrong.isEmpty(), "受保护操作不带令牌应 401，却：" + wrong);
    }

    @Test
    void noOperationReturnsServerError() throws Exception {
        List<String> serverErrors = new ArrayList<>();
        for (Map<String, Object> operation : OPERATIONS) {
            String method = (String) operation.get("method");
            String path = concretePath((String) operation.get("path"));
            for (String token : List.of(adminToken, noPermToken)) {
                HttpResponse<String> response = call(method, path, token, null);
                if (response.statusCode() >= 500) {
                    serverErrors.add(method + " " + operation.get("path")
                            + "（" + (token == adminToken ? "admin" : "noperm") + "）-> "
                            + response.statusCode() + " " + truncate(response.body()));
                }
            }
        }
        assertTrue(serverErrors.isEmpty(), "任何操作都不该 500，却：" + serverErrors);
    }

    // ───────────────────────── 辅助 ─────────────────────────

    /** 把契约里的 `{var}` 换成可路由的具体值：项目/工作类型用真值，其余用不存在的 id。 */
    static String concretePath(String template) {
        String path = template;
        path = path.replace("{projectSlug}", "pay").replace("{slug}", "pay").replace("{workType}", "functional");
        return path.replaceAll("\\{[^/}]+\\}", "999999");
    }

    private static String tokenOf(String username, String password) throws Exception {
        HttpResponse<String> response = call("POST", "/api/v1/auth/login", null,
                map("username", username, "password", password));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) envelope(response).get("data");
        return data == null ? null : (String) data.get("accessToken");
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            result.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return result;
    }

    private static HttpResponse<String> call(String method, String path, String token, Map<String, Object> body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(HttpResponse<String> response) {
        try {
            return (Map<String, Object>) JSON.readValue(response.body(), Map.class);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static String truncate(String text) {
        return text == null ? "" : (text.length() > 160 ? text.substring(0, 160) : text);
    }
}
