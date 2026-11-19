package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Json;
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
 * 声明式交易 S3（《平台公共/05-声明式交易》§3.3）：{@code response.rules} 按 {@code when}
 * （`<模板> == / != "字面"`，只做字符串比较）顺序取**首个命中**者，否则 {@code default}；仍不跑脚本。
 */
class DeclarativeRuleTest {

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
            "orders/transaction.yaml",
            "method: GET\npath: /api/orders/{orderId}\nresponse:\n  rules:\n"
                + "    - when: ${path.orderId} == \"404\"\n      status: 404\n      json: {error: 订单不存在}\n"
                + "    - when: ${query.type} == \"vip\"\n      json: {amount: 0, vip: true}\n"
                + "    - when: ${path.orderId} != \"7\"\n      status: 418\n      json: {error: 非 7}\n"
                + "  default:\n    status: 200\n    json: {orderId: \"${path.orderId}\", amount: 1520.40}\n"));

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

    private FullHttpResponse get(String uri) throws Exception {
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
    @DisplayName("rules 首个命中：== 走对应响应；否则 default")
    void firstMatchingRuleWins() throws Exception {
        FullHttpResponse r = get("/api/orders/404");
        assertNotNull(r);
        try {
            assertEquals(404, r.status().code());
            assertEquals("订单不存在", Json.MAPPER.readTree(
                r.content().toString(StandardCharsets.UTF_8)).get("error").asText());
        } finally {
            r.release();
        }

        FullHttpResponse v = get("/api/orders/7?type=vip");
        assertNotNull(v);
        try {
            assertEquals(200, v.status().code());
            var n = Json.MAPPER.readTree(v.content().toString(StandardCharsets.UTF_8));
            assertEquals(0, n.get("amount").asInt());
            assertTrue(n.get("vip").asBoolean());
        } finally {
            v.release();
        }

        // 无规则命中 → default（且 default 里 ${path.orderId} 仍插值）
        FullHttpResponse d = get("/api/orders/7");
        assertNotNull(d);
        try {
            assertEquals(200, d.status().code());
            assertEquals("7", Json.MAPPER.readTree(
                d.content().toString(StandardCharsets.UTF_8)).get("orderId").asText());
        } finally {
            d.release();
        }
    }

    @Test
    @DisplayName("!= 也按字符串比较；default 兜底")
    void notEqualsAndDefault() throws Exception {
        FullHttpResponse r = get("/api/orders/9");
        assertNotNull(r);
        try {
            assertEquals(418, r.status().code(), "9 != 7 ⇒ 走第三条规则");
        } finally {
            r.release();
        }
    }
}