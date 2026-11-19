package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件包**安装 / 启停 / 热重载 / 卸载**的集成流。装到**临时插件目录**（不写进版本库里的
 * `app/plugins`）——故本类单独 {@link ApiIntegrationBase#boot(Path)} 起一个空插件目录的实例。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class PluginLifecycleTests extends ApiIntegrationBase {

    private static Path pluginDir;

    @BeforeAll
    static void startServer() throws Exception {
        pluginDir = TestTemp.dir("hermitix-orbit-plugins");
        boot(pluginDir);
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
        if (pluginDir != null) {
            try (Stream<Path> paths = Files.walk(pluginDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // 清理失败不影响结果
                    }
                });
            }
        }
    }

    @Test
    void installEnableReloadUninstall() throws Exception {
        HttpResponse<String> up = sendMultipart("/api/v1/plugins/install", "packdemo.zip",
                pluginZip("packdemo", "Pack Demo"), map());
        assertEquals(0, json(up).get("code"), up.body());
        assertEquals("packdemo", data(up).get("id"));
        assertEquals(Boolean.TRUE, data(up).get("reloaded"));

        List<?> plugins = (List<?>) json(send("GET", "/api/v1/plugins", null)).get("data");
        assertTrue(plugins.stream().anyMatch(row -> "packdemo".equals(((Map<?, ?>) row).get("id"))),
                "安装后插件列表应含 packdemo");

        assertOk("PUT", "/api/v1/plugins/packdemo/enabled", map("enabled", false));
        assertOk("PUT", "/api/v1/plugins/packdemo/enabled", map("enabled", true));
        assertOk("POST", "/api/v1/plugins/reload", map());

        HttpResponse<String> deleted = send("DELETE", "/api/v1/plugins/packdemo", null);
        assertEquals(0, json(deleted).get("code"), deleted.body());
        assertEquals(Boolean.TRUE, data(deleted).get("uninstalled"));
    }

    @Test
    void installErrorBranches() throws Exception {
        String install = "/api/v1/plugins/install";
        // 空文件 / 非法 zip / 缺 plugin.json / 非法 id → 一律 1001
        assertEquals(1001, json(sendMultipart(install, "e.zip", new byte[0], map())).get("code"));
        assertEquals(1001, json(sendMultipart(install, "bad.zip",
                "not a zip".getBytes(StandardCharsets.UTF_8), map())).get("code"));
        assertEquals(1001, json(sendMultipart(install, "n.zip",
                zipOf(Map.of("readme.txt", "x")), map())).get("code"));
        assertEquals(1001, json(sendMultipart(install, "i.zip",
                zipOf(Map.of("plugin.json", "{\"id\":\"bad id\"}")), map())).get("code"));
        // 与已存在的**源码目录**同名 → 1001（安装接口只处理插件包）
        Files.createDirectories(pluginDir.resolve("srcdemo"));
        Files.writeString(pluginDir.resolve("srcdemo").resolve("plugin.json"), "{\"id\":\"srcdemo\"}");
        assertEquals(1001, json(sendMultipart(install, "s.zip", pluginZip("srcdemo", "Src"), map())).get("code"));
    }

    private static byte[] pluginZip(String id, String name) throws Exception {
        return zipOf(Map.of("plugin.json",
                "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"version\":\"1.0.0\"}"));
    }

    @Test
    void marketListAndInstall() throws Exception {
        // 未配置市场 → 列表为空；直接安装 → 1001
        assertEquals(0, json(send("GET", "/api/v1/plugins/market", null)).get("code"));
        assertEquals(1001, json(send("POST", "/api/v1/plugins/market/install", map("id", "packdemo"))).get("code"));

        byte[] zip = pluginZip("packdemo", "Pack Demo");
        String sha = sha256Hex(zip);
        HttpServer stub = HttpServer.create(new InetSocketAddress(0), 0);
        stub.createContext("/index.json", exchange -> respond(exchange, "application/json",
                ("{\"plugins\":[{\"id\":\"packdemo\",\"name\":\"Pack Demo\",\"version\":\"1.0.0\","
                        + "\"download\":\"packdemo.zip\",\"sha256\":\"" + sha + "\"}]}")
                        .getBytes(StandardCharsets.UTF_8)));
        stub.createContext("/packdemo.zip", exchange -> respond(exchange, "application/zip", zip));
        stub.createContext("/bad/index.json", exchange -> respond(exchange, "application/json", "not json".getBytes(StandardCharsets.UTF_8)));
        stub.start();
        try {
            String base = "http://127.0.0.1:" + stub.getAddress().getPort();
            assertOk("PUT", "/api/v1/system/config", map("plugin.market.url", base));

            List<?> market = (List<?>) json(send("GET", "/api/v1/plugins/market", null)).get("data");
            assertTrue(market.stream().anyMatch(row -> "packdemo".equals(((Map<?, ?>) row).get("id"))),
                    "市场应列出 packdemo");

            HttpResponse<String> installed = send("POST", "/api/v1/plugins/market/install", map("id", "packdemo"));
            assertEquals(0, json(installed).get("code"), installed.body());
            // 市场里没有的 id → 1001；索引解析失败 → 1001
            assertEquals(1001, json(send("POST", "/api/v1/plugins/market/install", map("id", "nope"))).get("code"));
            assertOk("PUT", "/api/v1/system/config", map("plugin.market.url", base + "/bad"));
            assertEquals(1001, json(send("GET", "/api/v1/plugins/market", null)).get("code"));

            assertOk("DELETE", "/api/v1/plugins/packdemo", null);
            assertOk("PUT", "/api/v1/system/config", map("plugin.market.url", ""));
        } finally {
            stub.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static String sha256Hex(byte[] content) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte value : digest) {
            hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return hex.toString();
    }

    private static byte[] zipOf(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @Test
    void installJavaJarPlugin() throws Exception {
        // 真编译一个最小 ApiHandler 打成 jar 插件 → 安装 → 路由生效 → 卸载
        HttpResponse<String> up = sendMultipart("/api/v1/plugins/install", "jardemo.jar",
                buildJarPlugin("jardemo"), map());
        assertEquals(0, json(up).get("code"), up.body());
        assertEquals("jardemo", data(up).get("id"));
        assertOk("GET", "/api/v1/jardemo/ping", null);   // jar 插件贡献的路由已挂上
        assertOk("DELETE", "/api/v1/plugins/jardemo", null);
    }

    @Test
    void jarWithoutManifestIsSkipped() throws Exception {
        // 直接丢一个没有 plugin.json 的 jar 进目录 → reload 时跳过它（不拖垮平台）
        Files.write(pluginDir.resolve("broken.jar"), zipOf(Map.of("readme.txt", "x")));
        try {
            assertOk("POST", "/api/v1/plugins/reload", map());
        } finally {
            Files.deleteIfExists(pluginDir.resolve("broken.jar"));
        }
    }

    @Test
    void directoryPluginBranches() throws Exception {
        // 目录插件：schema + sql 目录 + 路由；依赖缺失 / 被禁用 / 无 plugin.json 的目录 → 跳过
        Path good = Files.createDirectories(pluginDir.resolve("dirtest"));
        Files.createDirectories(good.resolve("db"));
        Files.createDirectories(good.resolve("sql"));
        Files.writeString(good.resolve("plugin.json"),
                "{\"id\":\"dirtest\",\"name\":\"Dir Test\",\"version\":\"1.0.0\","
                        + "\"schema\":{\"mysql\":\"db/schema-mysql.sql\"},"
                        + "\"api\":["
                        + "{\"method\":\"GET\",\"path\":\"/api/v1/dirtest/ping\","
                        + "\"handler\":\"com.bb_docs.hermitix.orbit.perf.ExecutionProgress\"},"
                        + "{\"method\":\"GET\",\"path\":\"/api/v1/dirtest/pub\","
                        + "\"handler\":\"com.bb_docs.hermitix.orbit.perf.ExecutionProgress\",\"anonymous\":true},"
                        + "{\"path\":\"/api/v1/dirtest/nomethod\","
                        + "\"handler\":\"com.bb_docs.hermitix.orbit.perf.ExecutionProgress\"},"
                        + "{\"method\":\"GET\",\"path\":\"/api/v1/dirtest/nohandler\"},"
                        + "{\"method\":\"GET\",\"path\":\"/api/v1/dirtest/ghost\","
                        + "\"handler\":\"com.bb_docs.hermitix.orbit.perf.NoSuchHandler\"}]}");
        Files.writeString(good.resolve("db").resolve("schema-mysql.sql"),
                "create table if not exists dirtest_t (id integer);");
        Files.writeString(good.resolve("sql").resolve("dirtest.sql"), "-- name: dirtest.ping\nselect 1 as one\n");

        // 依赖不满足 → 生效阶段跳过
        Path depMissing = Files.createDirectories(pluginDir.resolve("depmiss"));
        Files.writeString(depMissing.resolve("plugin.json"),
                "{\"id\":\"depmiss\",\"name\":\"Dep\",\"requires\":[\"ghost\"],\"api\":[]}");
        // 被禁用 → 生效阶段跳过
        Path disabled = Files.createDirectories(pluginDir.resolve("offplug"));
        Files.writeString(disabled.resolve("plugin.json"), "{\"id\":\"offplug\",\"name\":\"Off\",\"api\":[]}");
        // 目录下没有 plugin.json → 直接忽略
        Files.createDirectories(pluginDir.resolve("nojson"));
        // 声明的建表脚本不存在 → 记一条告警、跳过（不崩）
        Path schemaMissing = Files.createDirectories(pluginDir.resolve("schmiss"));
        Files.writeString(schemaMissing.resolve("plugin.json"),
                "{\"id\":\"schmiss\",\"name\":\"SchMiss\",\"schema\":{\"sqlite\":\"db/nope.sql\"},\"api\":[]}");

        try {
            assertOk("PUT", "/api/v1/system/config", map("plugin.offplug.enabled", "false"));
            assertOk("POST", "/api/v1/plugins/reload", map());
            List<?> plugins = (List<?>) json(send("GET", "/api/v1/plugins", null)).get("data");
            assertTrue(plugins.stream().anyMatch(row -> "dirtest".equals(((Map<?, ?>) row).get("id"))),
                    "目录插件 dirtest 应装载");
            // 匿名路由（addPluginPublic）无需令牌即可到达处理器（处理器自身报错无妨）
            assertTrue(sendAnon("GET", "/api/v1/dirtest/pub").statusCode() < 500);
        } finally {
            assertOk("PUT", "/api/v1/system/config", map("plugin.offplug.enabled", "true"));
            deleteTree(good);
            deleteTree(depMissing);
            deleteTree(disabled);
            deleteTree(pluginDir.resolve("nojson"));
            deleteTree(schemaMissing);
            assertOk("POST", "/api/v1/plugins/reload", map());
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 清理失败不影响
                }
            });
        } catch (IOException ignored) {
            // 忽略
        }
    }

    /** 编译一个最小 ApiHandler 并打成 jar 插件包（含 jar 内 plugin.json）。 */
    private static byte[] buildJarPlugin(String id) throws Exception {
        String source = """
                package demo;
                import com.bb_docs.hermitix.orbit.script.ScriptContext;
                import com.bb_docs.hermitix.orbit.spi.ApiHandler;
                import java.util.Map;
                public class JarDemoHandler implements ApiHandler {
                    public Object handle(ScriptContext ctx) { return ctx.ok(Map.of("pong", true)); }
                }
                """;
        Path src = TestTemp.dir("jarplugin-src");
        Path pkg = Files.createDirectories(src.resolve("demo"));
        Path java = pkg.resolve("JarDemoHandler.java");
        Files.writeString(java, source, StandardCharsets.UTF_8);
        Path classes = TestTemp.dir("jarplugin-out");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int rc = compiler.run(null, null, null,
                "-d", classes.toString(), "-classpath", System.getProperty("java.class.path"), java.toString());
        if (rc != 0) {
            throw new IllegalStateException("编译插件处理器失败，退出码 " + rc);
        }
        String manifest = "{\"id\":\"" + id + "\",\"name\":\"Jar Demo\",\"version\":\"1.0.0\","
                + "\"schema\":{\"mysql\":\"db/schema-mysql.sql\"},"   // 包内没有该条目 → 走「包内没有建表脚本」分支
                + "\"api\":[{\"method\":\"GET\",\"path\":\"/api/v1/" + id + "/ping\","
                + "\"handler\":\"demo.JarDemoHandler\"}]}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry("plugin.json"));
            jar.write(manifest.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry("demo/JarDemoHandler.class"));
            jar.write(Files.readAllBytes(classes.resolve("demo").resolve("JarDemoHandler.class")));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry("sql/jardemo.sql"));   // jar 插件的 SQL 目录（包内枚举）
            jar.write("-- name: jardemo.one\nselect 1 as one\n".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return out.toByteArray();
    }
}
