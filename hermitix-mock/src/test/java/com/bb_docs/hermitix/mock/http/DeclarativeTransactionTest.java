package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;

/**
 * 声明式交易 S1（《平台公共/05-声明式交易》§3）：{@code transaction.yaml} 用 {@code response:}
 * 声明固定响应，**不写 main.groovy、不跑脚本**——命中即由 handler 直接渲染写回。
 */
class DeclarativeTransactionTest {

    @TempDir
    Path tempRoot;

    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        ZipFixtures.zip(root.resolve("g.zip"), Map.of(
            "health/transaction.yaml",
            "method: GET\npath: /api/health\nresponse:\n  status: 200\n  text: OK\n"
                + "  headers:\n    X-Stub: hermitix",
            "greet/transaction.yaml",
            "method: GET\npath: /api/greet\nresponse:\n  json:\n    code: 0\n    message: hi",
            "gone/transaction.yaml",
            "method: GET\npath: /api/gone\nresponse:\n  status: 404\n  json:\n    error: nope"));

        engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        channel = new EmbeddedChannel(new HttpServerHandler(engine, executor,
            new Metrics("test", "test", "0")));
    }

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.finishAndReleaseAll();
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    private FullHttpResponse call(String uri) throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri,
            Unpooled.wrappedBuffer(new byte[0]));
        req.headers().set(HttpHeaderNames.CONTENT_LENGTH, 0);
        channel.writeInbound(req);
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof FullHttpResponse r) {
                return r;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return null;
    }

    @Test
    @DisplayName("response: 固定响应：无脚本，状态/体/头/Content-Type 正确")
    void fixedResponseServedWithoutScript() throws Exception {
        FullHttpResponse r = call("/api/health");
        assertNotNull(r, "应命中声明式交易");
        try {
            assertEquals(200, r.status().code());
            assertEquals("OK", r.content().toString(StandardCharsets.UTF_8));
            assertEquals("text/plain; charset=utf-8", r.headers().get(HttpHeaderNames.CONTENT_TYPE));
            assertEquals("hermitix", r.headers().get("X-Stub"));
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("response: 支持 JSON 体与自定义状态码")
    void jsonAndCustomStatus() throws Exception {
        FullHttpResponse g = call("/api/greet");
        assertNotNull(g);
        try {
            assertEquals(200, g.status().code());
            assertEquals("application/json; charset=utf-8", g.headers().get(HttpHeaderNames.CONTENT_TYPE));
            String body = g.content().toString(StandardCharsets.UTF_8);
            assertTrue(body.contains("\"code\":0") && body.contains("\"message\":\"hi\""),
                "JSON 体应含声明字段，实得: " + body);
        } finally {
            g.release();
        }

        FullHttpResponse nf = call("/api/gone");
        assertNotNull(nf);
        try {
            assertEquals(404, nf.status().code());
            assertTrue(nf.content().toString(StandardCharsets.UTF_8).contains("nope"));
        } finally {
            nf.release();
        }
    }

    @Test
    @DisplayName("main 与 response 同时声明 → 拒绝注册（二选一）")
    void bothMainAndResponseRejected() throws IOException {
        Path root = tempRoot.resolve("scripts2").resolve("httpServer");
        Files.createDirectories(root);
        ZipFixtures.zip(root.resolve("g.zip"), Map.of(
            "both/transaction.yaml",
            "method: GET\npath: /api/both\nmain: main.groovy\nentry: execute\n"
                + "response:\n  text: x",
            "both/main.groovy", "void execute(a, b) {}"));
        HttpGroovyScriptEngine e = new HttpGroovyScriptEngine(root.toString());
        e.setHotReloadEnabled(false);
        e.scanAll();
        assertNull(e.matchTransaction("/api/both", "GET"), "同时声明 main 与 response 应被拒绝");
        e.close();
    }
}