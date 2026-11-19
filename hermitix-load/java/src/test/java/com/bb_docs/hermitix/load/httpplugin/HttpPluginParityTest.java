package com.bb_docs.hermitix.load.httpplugin;

import com.bb_docs.hermitix.load.agent.DriverJson;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.httpdriver.Session;
import com.bb_docs.hermitix.load.proto.DriverHandle;
import com.bb_docs.hermitix.load.proto.JarPluginDriver;
import com.bb_docs.hermitix.load.proto.PluginDriver;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * web-http 插件与内置 HTTP 驱动的行为对拍（P0 迁移样板，docs/协议插件/插件方案.md §6）。
 *
 * <p>同一内嵌服务端（JDK 自带 HttpServer）、同一请求，两条路径的
 * statusCode / body / errKind 必须一致；errKind 用引擎六分类常量原样比对。
 * 插件路径经 JarPluginDriver 隔离加载器：HttpSpiImpl 与 httpdriver.Session
 * 都是 jar 自带副本，api 契约走白名单父加载器。
 */
class HttpPluginParityTest {

    private static HttpServer server;
    private static String base;
    private static DriverHandle plugin;
    private static Path tempDir;

    @BeforeAll
    static void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", ex -> bytes(ex, 200, "hello"));
        server.createContext("/nf", ex -> bytes(ex, 404, "not found"));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        tempDir = Files.createTempDirectory("httpplug");
        Path jar = tempDir.resolve("hermitix-plugin-web-http.jar");
        Manifest mf = new Manifest();
        Attributes ma = mf.getMainAttributes();
        ma.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        ma.putValue("hermitix-plugin", "true");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            putClass(out, HttpSpiImpl.class);
            putRes(out, "com/bb_docs/hermitix/load/httpplugin/HttpSpiImpl$S.class");
            putClass(out, Session.class);
            out.putNextEntry(new JarEntry("META-INF/services/com.bb_docs.hermitix.load.proto.spi.DriverSpi"));
            out.write(HttpSpiImpl.class.getName().getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        plugin = JarPluginDriver.loadAll(jar).get(0);
    }

    @AfterAll
    static void tearDown() throws Exception {
        server.stop(0);
        try (var walk = Files.walk(tempDir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                    // 被隔离加载器锁住的 jar 删不掉就算了,在系统临时区不碍事。
                }
            });
        }
    }

    private static void bytes(com.sun.net.httpserver.HttpExchange ex, int code, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    private static void putClass(JarOutputStream out, Class<?> c) throws Exception {
        putRes(out, c.getName().replace('.', '/') + ".class");
    }

    /** 私有嵌套类（如 HttpSpiImpl$S）不以类字面量引用，按资源名取。 */
    private static void putRes(JarOutputStream out, String res) throws Exception {
        try (InputStream in = HttpPluginParityTest.class.getClassLoader().getResourceAsStream(res)) {
            if (in == null) {
                throw new IllegalStateException("测试类资源缺失: " + res);
            }
            out.putNextEntry(new JarEntry(res));
            in.transferTo(out);
        }
    }

    private Result viaPlugin(String url, Map<String, Object> extra) {
        long h = plugin.open(PluginDriver.SessionConfig.of(base, 5000, Map.of()));
        try {
            java.util.Map<String, Object> msg = new java.util.LinkedHashMap<>();
            msg.put("method", "GET");
            msg.put("url", url);
            msg.putAll(extra);
            return DriverJson.parse(plugin.doOnce(h, "s", msg), "s");
        } finally {
            plugin.closeSession(h);
        }
    }

    private Result viaBuiltin(String url) {
        return new Session(1, Duration.ofSeconds(5), Duration.ofSeconds(5))
                .execute("s", HttpRequest.of("GET", url));
    }

    @Test
    void ok200Parity() {
        Result a = viaBuiltin(base + "/ok");
        Result b = viaPlugin(base + "/ok", Map.of());
        assertEquals(a.statusCode, b.statusCode);
        assertEquals(a.body, b.body);
        assertEquals(a.errKind, b.errKind);
        assertEquals(a.err == null, b.err == null);
        assertTrue(a.duration.toNanos() > 0, "内置路径每条都带耗时");
    }

    @Test
    void notFound404IsProtocolErrorOnBothPaths() {
        Result a = viaBuiltin(base + "/nf");
        Result b = viaPlugin(base + "/nf", Map.of());
        assertEquals(a.statusCode, b.statusCode);
        assertEquals(a.body, b.body);
        assertEquals(a.errKind, b.errKind);
        assertEquals(a.err == null, b.err == null);
    }

    @Test
    void connectionRefusedIsTransportErrorOnBothPaths() {
        Result a = viaBuiltin("http://127.0.0.1:1/ok");
        Result b = viaPlugin("http://127.0.0.1:1/ok", Map.of());
        assertEquals(a.statusCode, b.statusCode);
        assertEquals(a.errKind, b.errKind);
        assertEquals(a.err == null, b.err == null);
    }

    @Test
    void missingUrlIsScriptErrorOnPluginPath() {
        Result b = viaPlugin(base + "/ok", Map.of("url", ""));
        assertEquals(0, b.statusCode);
        assertEquals(com.bb_docs.hermitix.load.api.ErrKind.SCRIPT_ERROR, b.errKind);
        assertTrue(b.err != null);
    }
}