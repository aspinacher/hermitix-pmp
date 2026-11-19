package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.httpdriver.Session;
import com.bb_docs.hermitix.load.proto.DriverHandle;
import com.bb_docs.hermitix.load.proto.JarPluginDriver;
import com.bb_docs.hermitix.load.proto.PluginDriver;
import com.bb_docs.hermitix.load.proto.PluginRegistry;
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

/**
 * UserSessions 分派层的插件路径对拍（P0 后半②的引擎接线面）。
 *
 * <p>同一条请求走两条路：内置 HTTP（driver 为 null，msg 是 HttpRequest）
 * 与插件路径（driver=web-http jar，msg 是 Map）——经 PluginSession /
 * DriverJson.parse 的完整接线后，statusCode / body / errKind 必须一致。
 */
class PluginPathParityTest {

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

        tempDir = Files.createTempDirectory("agentplug");
        Path jar = tempDir.resolve("hermitix-plugin-web-http.jar");
        Manifest mf = new Manifest();
        Attributes ma = mf.getMainAttributes();
        ma.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        ma.putValue("hermitix-plugin", "true");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            putClass(out, com.bb_docs.hermitix.load.httpplugin.HttpSpiImpl.class);
            putRes(out, "com/bb_docs/hermitix/load/httpplugin/HttpSpiImpl$S.class");
            putClass(out, Session.class);
            out.putNextEntry(new JarEntry("META-INF/services/com.bb_docs.hermitix.load.proto.spi.DriverSpi"));
            out.write("com.bb_docs.hermitix.load.httpplugin.HttpSpiImpl".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        PluginRegistry r = PluginRegistry.loadFrom(tempDir);
        plugin = r.get("web-http");
    }

    @AfterAll
    static void tearDown() throws Exception {
        server.stop(0);
        try (var walk = Files.walk(tempDir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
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

    private static void putRes(JarOutputStream out, String res) throws Exception {
        try (InputStream in = PluginPathParityTest.class.getClassLoader().getResourceAsStream(res)) {
            if (in == null) {
                throw new IllegalStateException("测试类资源缺失: " + res);
            }
            out.putNextEntry(new JarEntry(res));
            in.transferTo(out);
        }
    }

    @Test
    void ok200ParityThroughUserSessions() {
        try (UserSessions builtin = new UserSessions(null, null,
                Duration.ofSeconds(5), Duration.ofSeconds(5));
             UserSessions via = new UserSessions(plugin,
                PluginDriver.SessionConfig.of(base, 5000, Map.of()),
                Duration.ofSeconds(5), Duration.ofSeconds(5))) {
            Result a = builtin.execute(1, "s", HttpRequest.of("GET", base + "/ok"));
            Result b = via.execute(1, "s", Map.of("method", "GET", "url", base + "/ok"));
            assertEquals(a.statusCode, b.statusCode);
            assertEquals(a.body, b.body);
            assertEquals(a.errKind, b.errKind);
            // 会话按用户缓存:同一用户第二次执行走已建会话,结果一致。
            Result b2 = via.execute(1, "s", Map.of("method", "GET", "url", base + "/ok"));
            assertEquals(b.statusCode, b2.statusCode);
            assertEquals(b.body, b2.body);
        }
    }

    @Test
    void notFound404ParityThroughUserSessions() {
        try (UserSessions builtin = new UserSessions(null, null,
                Duration.ofSeconds(5), Duration.ofSeconds(5));
             UserSessions via = new UserSessions(plugin,
                PluginDriver.SessionConfig.of(base, 5000, Map.of()),
                Duration.ofSeconds(5), Duration.ofSeconds(5))) {
            Result a = builtin.execute(1, "s", HttpRequest.of("GET", base + "/nf"));
            Result b = via.execute(1, "s", Map.of("method", "GET", "url", base + "/nf"));
            assertEquals(a.statusCode, b.statusCode);
            assertEquals(a.body, b.body);
            assertEquals(a.errKind, b.errKind);
        }
    }
}