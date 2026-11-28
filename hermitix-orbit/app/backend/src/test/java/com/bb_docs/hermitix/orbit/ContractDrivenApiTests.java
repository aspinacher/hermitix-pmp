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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **契约驱动**功能测试：以**运行时路由表导出的** OpenAPI 3（{@code GET /api/v1/system/openapi.json}）为**入参**，
 * 把**每一个操作**都打一遍——
 *
 * <ul>
 *   <li>受保护的操作**不带令牌** → 必须 401（认证分支）；</li>
 *   <li>管理员令牌 → 打进去（覆盖处理器 + 项目解析 + 校验分支），**任何操作不得 500**；</li>
 *   <li>**无权限用户**令牌 → 打进去（覆盖 403 权限分支），同样不得 500。</li>
 * </ul>
 *
 * <p>契约即入参、实现即文档：路由一改，这份测试自动跟着覆盖新端点——是冲覆盖率与回归安全的主手段。
 * 契约取自运行中的内核（不读任何文档文件，也不读归档区），故恒与实现一致。</p>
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

    /**
     * **从运行中的内核取契约**，打平成操作清单。
     *
     * <p>契约源＝{@code GET /api/v1/system/openapi.json}——内核按**当前路由表**实时导出的 OpenAPI 3。
     * 早期版本从 {@code docs/06_接口参考/openapi.json} 读快照，2026-11-25 文档体系重构后该快照已随旧
     * 文档树进入只读归档区（归档区禁引为规格），快照即失效。改为运行时自取后有两个好处：
     * 契约永远与实现一致；**新增端点自动进入回归网**——路由一改，这个测试立刻跟着覆盖，
     * 不需要有人记得改测试。</p>
     */
    @SuppressWarnings("unchecked")
    private static void loadContract() throws Exception {
        HttpResponse<String> response = call("GET", "/api/v1/system/openapi.json", adminToken, null);
        if (response.statusCode() != 200) {
            // 导出面若要求匿名可读则退回匿名再取一次；两条路都断才算环境问题。
            response = call("GET", "/api/v1/system/openapi.json", null, null);
        }
        assertEquals(200, response.statusCode(), "取运行时 OpenAPI 契约失败：" + truncate(response.body()));
        Map<String, Object> doc = (Map<String, Object>) JSON.readValue(response.body(), Map.class);
        Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
        assertTrue(paths != null && !paths.isEmpty(), "运行时导出的契约缺少 paths");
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

    /**
     * 开放集成域（M05）端点在契约里必须齐备——该域是目标态 19 域重构的**首个新域**，
     * 它的 14 个端点一旦漏注册，页面就会 404 而回归网不会报警。
     */
    @Test
    void contractCoversOpenIntegrationDomain() {
        List<String> expected = List.of(
                "/api/v1/open/api-keys",
                "/api/v1/open/webhooks",
                "/api/v1/open/webhooks/{id}",
                "/api/v1/open/webhooks/{id}/deliveries",
                "/api/v1/open/connectors",
                "/api/v1/open/connectors/{id}",
                "/api/v1/open/connectors/{id}/test",
                "/api/v1/open/event-schemas");
        List<String> actual = OPERATIONS.stream()
                .map(op -> (String) op.get("path"))
                .distinct()
                .filter(path -> path.startsWith("/api/v1/open/"))
                .toList();
        List<String> missing = expected.stream().filter(path -> !actual.contains(path)).toList();
        assertTrue(missing.isEmpty(), "开放集成域端点未进契约，缺：" + missing + "；实有：" + actual);
        assertTrue(actual.size() >= 8, "开放集成域端点数偏少，实有：" + actual);
    }

    @Test
    void contractCoversDefectDomain() {
        List<String> actual = OPERATIONS.stream()
                .map(op -> op.get("method") + " " + op.get("path"))
                .filter(operation -> {
                    String path = operation.substring(operation.indexOf(' ') + 1);
                    return path.contains("/defects") || path.contains("/project-defects")
                            || path.startsWith("/api/v1/defect-")
                            || path.equals("/api/v1/projects/{projectSlug}/{workType}/iterations");
                })
                .toList();
        assertEquals(28, actual.size(), "缺陷域运行时操作数不符：" + actual);
        List<String> expected = List.of(
                "GET /api/v1/projects/{projectSlug}/{workType}/defects",
                "POST /api/v1/projects/{projectSlug}/{workType}/defects",
                "PUT /api/v1/projects/{projectSlug}/{workType}/defects/{id}",
                "DELETE /api/v1/projects/{projectSlug}/{workType}/defects/{id}",
                "POST /api/v1/projects/{projectSlug}/{workType}/defects/{id}/transition",
                "GET /api/v1/projects/{projectSlug}/{workType}/defects/{id}/transitions",
                "POST /api/v1/projects/{projectSlug}/{workType}/defects/{id}/links",
                "POST /api/v1/projects/{projectSlug}/{workType}/defects/{id}/attachments",
                "POST /api/v1/projects/{projectSlug}/{workType}/cases/{id}/defects",
                "POST /api/v1/projects/{projectSlug}/{workType}/requirements/{id}/defects");
        List<String> missing = expected.stream().filter(operation -> !actual.contains(operation)).toList();
        assertTrue(missing.isEmpty(), "缺陷域端点未进运行时契约：" + missing);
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
