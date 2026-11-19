package com.bb_docs.hermitix.load.serve;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎服务端的契约测试：HTTP 真起、发现文件、启停闭环。
 *
 * <p>这是桌面端（Rust）将要对接的接口——这里的每个断言都是两边的契约。
 */
class EngineServerTest {

    /** 简单回显路由：验证分发与错误形态。 */
    private static EngineServer start(EngineServer.Handler h, Path discovery)
            throws Exception {
        return EngineServer.start(0, discovery, h);
    }

    @Test
    void httpBindsAndAnswers(@TempDir Path dir) throws Exception {
        EngineServer s = start((m, p, b) -> "{\"ok\":\"" + p + "\"}",
                dir.resolve("engine.json"));
        try {
            HttpClient c = HttpClient.newHttpClient();
            HttpResponse<String> r = c.send(
                    java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.port() + "/api/ping")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, r.statusCode());
            assertTrue(r.body().contains("/api/ping"), r.body());
        } finally {
            s.close();
        }
    }

    /** 发现文件：桌面端启动时读它拿端口/管道名。 */
    @Test
    void discoveryFileWrittenAndCleaned(@TempDir Path dir) throws Exception {
        Path df = dir.resolve("engine.json");
        EngineServer s = start((m, p, b) -> "{}", df);
        try {
            assertTrue(Files.isRegularFile(df), "启动后应有发现文件");
            String json = Files.readString(df, StandardCharsets.UTF_8);
            assertTrue(json.contains("\"port\":" + s.port()), json);
            assertTrue(json.contains("\"pipe\":"), json);
            assertTrue(json.contains("\"pid\":"), json);
        } finally {
            s.close();
        }
        assertFalse(Files.exists(df), "close 应删掉发现文件——否则桌面读到死端口");
    }

    /** 错误形态统一是 {"error":"..."}：桌面按这个键判失败。 */
    @Test
    void handlerExceptionBecomes500WithError(@TempDir Path dir) throws Exception {
        EngineServer s = start((m, p, b) -> {
            throw new IllegalStateException("引擎炸了");
        }, dir.resolve("engine.json"));
        try {
            HttpClient c = HttpClient.newHttpClient();
            HttpResponse<String> r = c.send(
                    java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.port() + "/api/boom")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(500, r.statusCode());
            assertTrue(r.body().contains("\"error\":\"引擎炸了\""), r.body());
        } finally {
            s.close();
        }
    }

    /** NotFound 是 404（不是 500——路由不存在是调用方的错）。 */
    @Test
    void unknownRouteIs404(@TempDir Path dir) throws Exception {
        // 用真 EngineApi(它的 dispatch 对未知路由抛 NotFound):
        // 用假 handler 的话这条测的是"假 handler 永远 200",没意义。
        com.bb_docs.hermitix.load.serve.EngineApi api =
                new com.bb_docs.hermitix.load.serve.EngineApi(dir);
        EngineServer s = EngineServer.start(0, dir.resolve("engine.json"),
                api::dispatch);
        try {
            HttpClient c = HttpClient.newHttpClient();
            HttpResponse<String> r = c.send(
                    java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.port() + "/api/nope")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, r.statusCode());
            assertTrue(r.body().contains("未知接口"), r.body());
        } finally {
            s.close();
        }
    }

    /**
     * C/S 鉴权:token 非空时,无 Bearer 的请求 401(带可行动信息);
     * 带对 token 的请求通过;ping 豁免(桌面探测连接用)。
     */
    @Test
    void tokenAuthEnforced(@TempDir Path dir) throws Exception {
        com.bb_docs.hermitix.load.serve.EngineApi api = new com.bb_docs.hermitix.load.serve.EngineApi(dir);
        EngineServer s = EngineServer.start(0, dir.resolve("engine.json"),
                api::dispatch, "s3cret");
        try {
            java.net.http.HttpClient c = java.net.http.HttpClient.newHttpClient();
            // 无 token → 401
            var r1 = c.send(java.net.http.HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + s.port() + "/api/scenarios"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, r1.statusCode());
            assertTrue(r1.body().contains("令牌不匹配"), r1.body());
            // 错 token → 401
            var r2 = c.send(java.net.http.HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + s.port() + "/api/scenarios"))
                    .header("Authorization", "Bearer wrong").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, r2.statusCode());
            // 对 token → 200
            var r3 = c.send(java.net.http.HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + s.port() + "/api/scenarios"))
                    .header("Authorization", "Bearer s3cret").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, r3.statusCode());
            // ping 豁免(桌面探测连接)
            var r4 = c.send(java.net.http.HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + s.port() + "/api/ping"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, r4.statusCode());
        } finally {
            s.close();
        }
    }

    /** 两个实例并存（随机端口的意义：多引擎实例不互相抢端口）。 */
    @Test
    void twoInstancesCoexist(@TempDir Path dir) throws Exception {
        EngineServer a = start((m, p, b) -> "{\"who\":\"a\"}", dir.resolve("a.json"));
        EngineServer second = start((m, p, b) -> "{\"who\":\"b\"}", dir.resolve("b.json"));
        try {
            assertTrue(a.port() != second.port(), "随机端口应不同");
        } finally {
            a.close();
            second.close();
        }
    }

    /**
     * D6 回归钉(hermitix-mock 实测教训,2026-11-18):Netty 4.2+JDK25 下
     * 异步停机的时序侥幸失效——停机不同步排空的话,固定端口快速重绑
     * 必撞 Address already in use。此测试把"停了就必须真的让出端口"
     * 钉成契约(对生产快速重启是硬要求,非纯测试修补)。
     */
    @Test
    void fixedPortRebindAfterClose(@TempDir Path dir) throws Exception {
        int port;
        try (var probe = new java.net.ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        EngineServer s = EngineServer.start(port, dir.resolve("engine.json"),
                (m, p, b) -> "{}");
        s.close();
        // 紧接着同端口再绑:停机不同步排空的话这里必炸
        EngineServer s2 = EngineServer.start(port, dir.resolve("engine2.json"),
                (m, p, b) -> "{}");
        try {
            assertEquals(port, s2.port());
        } finally {
            s2.close();
        }
    }

    /**
     * SSE 连接契约(Netty 化核心收益):/api/run/stream 以 text/event-stream
     * 应答;连接断开后服务端必须退订 MetricsTap——不再有"一连接一 park
     * 线程到进程结束"的旧边界(原 JDK HttpServer 实测缺陷)。
     */
    @Test
    void sseStreamOpensAndUnsubscribesOnDisconnect(@TempDir Path dir) throws Exception {
        EngineServer s = start((m, p, b) -> "{}", dir.resolve("engine.json"));
        try {
            HttpClient c = HttpClient.newHttpClient();
            var r = c.send(
                    HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + s.port() + "/api/run/stream")).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, r.statusCode());
            assertTrue(r.headers().firstValue("Content-Type").orElse("")
                    .contains("text/event-stream"), r.headers().toString());
            assertEquals(1, com.bb_docs.hermitix.load.agent.MetricsTap.get()
                    .subscriberCount(), "连接建立即订阅");
            r.body().close(); // 客户端断开
            // 给服务端一点时间走 closeFuture 退订
            for (int i = 0; i < 20 && com.bb_docs.hermitix.load.agent.MetricsTap.get()
                    .subscriberCount() > 0; i++) {
                Thread.sleep(100);
            }
            assertEquals(0, com.bb_docs.hermitix.load.agent.MetricsTap.get()
                    .subscriberCount(), "断开后必须退订(不再 park 线程)");
        } finally {
            s.close();
        }
    }
}