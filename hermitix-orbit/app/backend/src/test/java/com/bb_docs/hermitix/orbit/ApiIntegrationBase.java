package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.server.OrbitServer;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * **插件全量**黑盒集成的公共基座：真起端口 + 装载**真实插件目录**（`app/plugins`，宿主一并编译到
 * `target/classes`，源目录插件的类走应用类加载器），把各插件的**集合级接口**打一遍——这是覆盖率的主杠杆：
 * 一次就把路由 / 认证 / 权限 / 项目解析 / 统一信封 + 各处理器与 SQL 全都跑起来。
 *
 * <p>与 {@code HermitixSmokeTests} 的分工：那个只装 demo 插件、验**内核**链路；这里装**全部业务插件**、
 * 把业务面跑起来。与 Python 的 {@code --task api_smoke} 互补：那套是端到端人工冒烟（进程外，不进覆盖率），
 * 这里是把同样的面在**被测 JVM 内**跑一遍，进 JaCoCo。</p>
 *
 * <p>用例按主题分到 {@link ApiIntegrationTests}（内核 / 项目 / 看板 / 缺陷）与 {@link ApiIntegrationOpsTests}
 * （运维 / 通知 / 性能执行链 / SSO）两个子类；JUnit 不继承父类的 {@code @BeforeAll}，故各子类自己声明
 * 生命周期并调 {@link #boot()} / {@link #shutdown()}。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
public abstract class ApiIntegrationBase {

    protected static final ObjectMapper JSON = new ObjectMapper();
    protected static final String F = "/api/v1/projects/pay/functional";

    protected static OrbitServer server;
    protected static String base;
    protected static HttpClient http;
    protected static String token;

    /** 平台级集合接口（不按项目隔离）。 */
    protected static final List<String> PLATFORM_GETS = List.of(
            "/api/v1/users", "/api/v1/roles", "/api/v1/departments", "/api/v1/departments/options",
            "/api/v1/audit-logs", "/api/v1/nodes", "/api/v1/notification-channels",
            "/api/v1/notification-channels/records", "/api/v1/mock-instances",
            "/api/v1/defect-categories?workType=functional", "/api/v1/diag-rules",
            "/api/v1/ops/resources/machines", "/api/v1/ops/resources/actiontemplates", "/api/v1/ops/resources/pipelines",
            "/api/v1/artifacts", "/api/v1/system/grafana",
            "/api/v1/me/notes", "/api/v1/me/note-canvases", "/api/v1/me/docs/tree",
            "/api/v1/me/todos", "/api/v1/me/defects", "/api/v1/me/executions");

    /** 项目级集合接口（工作空间 = pay × functional）。 */
    protected static final List<String> PROJECT_GETS = List.of(
            "/board", "/lanes", "/todos", "/board/export", "/project-board/export", "/board/share",
            "/webhooks", "/webhook-records", "/notes", "/canvases", "/project-canvases",
            "/schedules", "/schedule-categories", "/workdays", "/meetings",
            "/defects", "/defects/statistics", "/project-defects", "/iterations",
            "/docs", "/docs/tree", "/project-docs/tree", "/plans", "/cases", "/scripts", "/fecases", "/seccases",
            "/scenarios", "/files", "/perf-settings", "/executions", "/perf-plans", "/report-templates",
              "/monitor-topology", "/reports");

    /** 起一次应用（独立临时 SQLite + 真实 `app/plugins`）+ 建管理员 / 系统 / 项目，供整个测试类共用。 */
    protected static void boot() throws Exception {
        boot(Path.of("app/plugins").toAbsolutePath(), null);
    }

    /** 同上，但插件目录可指定（如安装/卸载用例用**临时目录**，避免写进版本库里的 plugins-src）。 */
    protected static void boot(Path pluginDir) throws Exception {
        boot(pluginDir, null);
    }

    /** 同上，`webDir` 非空时指定前端静态资源根（验证静态资源 / SPA 回退）。 */
    protected static void boot(Path pluginDir, String webDir) throws Exception {
        PlatformConfig config = new PlatformConfig();
        config.port = 0;
        config.dialect = "mysql";
        Path root = TestTemp.dir("hermitix-orbit-it");
        config.databaseUrl = "jdbc:h2:" + root.resolve("it.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.pluginDir = pluginDir.toString();
        config.webDir = webDir;
        config.jwtSecret = "test-secret-test-secret-test-secret-32";

        server = HermitixApplication.start(config);
        base = "http://localhost:" + HermitixApplication.realPort(server);
        http = HttpClient.newHttpClient();

        assertOk("POST", "/api/v1/auth/register",
                map("username", "admin", "password", "Admin@123456", "nickname", "平台管理员"));
        token = (String) data(send("POST", "/api/v1/auth/login",
                map("username", "admin", "password", "Admin@123456"))).get("accessToken");
        assertNotNull(token, "管理员登录应返回令牌");
        assertOk("POST", "/api/v1/systems", map("name", "IT 系统", "code", "it-sys"));
        assertOk("POST", "/api/v1/projects",
                map("name", "支付服务", "slug", "pay", "systemCode", "it-sys", "visibility", "PUBLIC"));
    }

    protected static void shutdown() throws Exception {
        if (server != null) {
            server.stop();
        }
    }

    // ───────────────────────── 辅助 ─────────────────────────

    protected static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            result.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return result;
    }

    protected static HttpResponse<String> send(String method, String path, Map<String, Object> body) throws Exception {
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
    protected static Map<String, Object> json(HttpResponse<String> response) {
        try {
            return (Map<String, Object>) JSON.readValue(response.body(), Map.class);
        } catch (Exception ex) {
            throw new IllegalStateException("响应不是 JSON 信封：" + response.body(), ex);
        }
    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> data(HttpResponse<String> response) {
        return (Map<String, Object>) json(response).get("data");
    }

    /** 响应里的 `data` 是**数组**时取它（列表类接口）。 */
    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> dataList(HttpResponse<String> response) {
        return (List<Map<String, Object>>) json(response).get("data");
    }

    /** 发一个**原始 JSON** 请求体（用于顶层是数组/标量的接口，如菜单配置全量覆盖）。 */
    protected static HttpResponse<String> sendJson(String method, String path, String bodyJson) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        builder.header("Content-Type", "application/json");
        builder.method(method, HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 发一个 `application/x-www-form-urlencoded` 请求体（如 SAML 的 HTTP-POST 回包）。 */
    protected static HttpResponse<String> sendForm(String method, String path, String formBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        builder.header("Content-Type", "application/x-www-form-urlencoded");
        builder.method(method, HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 不带令牌发请求（验未认证 401）。 */
    protected static HttpResponse<String> sendAnon(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** 指定 `Authorization` 头原样发请求（验令牌解析分支）。 */
    protected static HttpResponse<String> sendWithAuth(String method, String path, String authHeader) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Authorization", authHeader)
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** 用**指定的 bearer 令牌**（非全局 admin 令牌）发请求，可带 JSON 体——验「换个用户」的分支。 */
    protected static HttpResponse<String> sendAs(String method, String path, String bearer,
                                                 Map<String, Object> body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(
                    JSON.writeValueAsString(body), StandardCharsets.UTF_8));
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 发**原始字节体**（可构造非法 UTF-8，验请求体解码分支）。 */
    protected static HttpResponse<String> sendBytes(String method, String path, String contentType, byte[] body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        builder.header("Content-Type", contentType);
        builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    protected static void assertOk(String method, String path, Map<String, Object> body) throws Exception {
        HttpResponse<String> response = send(method, path, body);
        assertEquals(0, json(response).get("code"), method + " " + path + " -> " + response.body());
    }

    protected static long create(String method, String path, Map<String, Object> body) throws Exception {
        HttpResponse<String> response = send(method, path, body);
        assertEquals(0, json(response).get("code"), method + " " + path + " -> " + response.body());
        Object id = data(response).get("id");
        return id == null ? 0L : ((Number) id).longValue();
    }

    /** 在 GET 列表里按某字段值找 id。 */
    protected static long findId(String method, String path, String field, Object value) throws Exception {
        List<?> rows = (List<?>) json(send(method, path, null)).get("data");
        for (Object item : rows) {
            Map<?, ?> row = (Map<?, ?>) item;
            if (value.equals(row.get(field))) {
                return ((Number) row.get("id")).longValue();
            }
        }
        return -1;
    }

    /** 发一个 multipart/form-data 请求（`fields` 为普通字段，`file` 为文件字段）。 */
    protected static HttpResponse<String> sendMultipart(String path, String fileName, byte[] content,
                                                        Map<String, Object> fields) throws Exception {
        String boundary = "----hermitix-orbit" + System.nanoTime();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + entry.getKey()
                    + "\"\r\n\r\n" + entry.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + fileName + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 在给定秒数内从流里连续读帧，直到读到含 `needle` 的帧；返回已读到的全部文本（供断言）。 */
    protected static String readUntil(InputStream in, String needle, long seconds) throws Exception {
        long deadline = System.currentTimeMillis() + seconds * 1000;
        StringBuilder seen = new StringBuilder();
        while (System.currentTimeMillis() < deadline) {
            String frame = readFrame(in, Math.max(200, deadline - System.currentTimeMillis()));
            if (frame.isEmpty()) {
                break;
            }
            seen.append(frame);
            if (frame.contains(needle)) {
                break;
            }
        }
        return seen.toString();
    }

    /** 带超时地从流里读一段（SSE 长连接不会关闭，故用独立线程 + 超时，避免主线程挂死）。 */
    private static String readFrame(InputStream in, long millis) throws Exception {
        CompletableFuture<String> frame = new CompletableFuture<>();
        Thread reader = new Thread(() -> {
            try {
                byte[] buffer = new byte[512];
                int read = in.read(buffer);
                frame.complete(read <= 0 ? "" : new String(buffer, 0, read, StandardCharsets.UTF_8));
            } catch (Exception ex) {
                frame.complete("");
            }
        });
        reader.setDaemon(true);
        reader.start();
        try {
            return frame.get(millis, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException ex) {
            return "";
        }
    }
}
