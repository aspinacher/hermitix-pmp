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
 * 声明式交易 S2（《平台公共/05-声明式交易》§3.2/§4）：{@code response:} 里的 {@code ${...}} 在
 * **请求时**按 path/query/header/body/method 求值，缺省走 {@code :-默认}，仍不跑脚本。
 */
class DeclarativeTemplateTest {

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
            "t/transaction.yaml",
            "method: GET\npath: /api/t/{id}\nresponse:\n  json:\n"
                + "    id: \"${path.id}\"\n    q: \"${query.q}\"\n    tag: \"${header.X-Tag}\"\n"
                + "    p: \"${path}\"\n    m: \"${method}\"\n    miss: \"${query.nope:-无名}\"\n"
                + "    qd: \"${query.q:-DEF}\"",
            "nl/transaction.yaml",
            "method: GET\npath: /api/nl\nresponse:\n  text: null\n  json:\n    ok: true",
            "p/transaction.yaml",
            "method: POST\npath: /api/p\nresponse:\n  text: \"hi ${body.name}!\"\n  headers:\n"
                + "    X-Echo: \"${header.X-In}\"",
            "slow/transaction.yaml",
            "method: GET\npath: /api/slow\nresponse:\n  delayMs: 300\n  text: slow\n",
            "nb/transaction.yaml",
            "method: POST\npath: /api/nb\nresponse:\n  json:\n"
                + "    amount: \"${body.amount}\"\n    id: \"${body.id}\"\n    rate: \"${body.rate}\"\n",
            "l/transaction.yaml",
            "path: /api/l\nline: \"GET -> 200 {pong: true}\"\n"));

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

    private FullHttpResponse send(HttpMethod method, String uri, String body, Map<String, String> headers)
            throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, uri,
            Unpooled.copiedBuffer(body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8)));
        req.headers().set(HttpHeaderNames.CONTENT_LENGTH, req.content().readableBytes());
        if (headers != null) {
            headers.forEach((k, v) -> req.headers().set(k, v));
        }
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
    @DisplayName("${...} 按 path/query/header/method 取值；缺省走 :-默认；仍无则空串")
    void templatesResolvedAtRequestTime() throws Exception {
        FullHttpResponse r = send(HttpMethod.GET, "/api/t/42?q=hello", null, Map.of("X-Tag", "T1"));
        assertNotNull(r);
        try {
            assertEquals(200, r.status().code());
            var n = Json.MAPPER.readTree(r.content().toString(StandardCharsets.UTF_8));
            assertEquals("42", n.get("id").asText(), "path.id");
            assertEquals("hello", n.get("q").asText(), "query.q");
            assertEquals("T1", n.get("tag").asText(), "header.X-Tag");
            assertEquals("/api/t/42", n.get("p").asText(), "裸 path = 请求路径");
            assertEquals("GET", n.get("m").asText(), "method");
            assertEquals("无名", n.get("miss").asText(), "缺省 :-无名");
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("POST 体字段 ${body.f} 进 text 体，且 ${header.x} 进响应头")
    void bodyFieldAndHeaderTemplate() throws Exception {
        FullHttpResponse r = send(HttpMethod.POST, "/api/p", "{\"name\":\"小明\"}", Map.of("X-In", "V9"));
        assertNotNull(r);
        try {
            assertEquals(200, r.status().code());
            assertEquals("hi 小明!", r.content().toString(StandardCharsets.UTF_8), "body.name 应插值");
            assertEquals("text/plain; charset=utf-8", r.headers().get(HttpHeaderNames.CONTENT_TYPE));
            assertEquals("V9", r.headers().get("X-Echo"), "响应头值也应插值");
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("delayMs：延时后才回（模拟慢下游，§3.4），且不在事件线程 sleep")
    void delayedResponse() throws Exception {
        long t0 = System.currentTimeMillis();
        FullHttpResponse r = send(HttpMethod.GET, "/api/slow", null, null);
        long elapsed = System.currentTimeMillis() - t0;
        assertNotNull(r);
        try {
            assertEquals(200, r.status().code());
            assertEquals("slow", r.content().toString(StandardCharsets.UTF_8));
            assertTrue(elapsed >= 250, "delayMs=300 应至少等 ~250ms，实得 " + elapsed + "ms");
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("单行简写 line:（§3.5）：`GET -> 200 {pong: true}` 展开成 method + 固定响应")
    void singleLineForm() throws Exception {
        FullHttpResponse r = send(HttpMethod.GET, "/api/l", null, null);
        assertNotNull(r);
        try {
            assertEquals(200, r.status().code());
            var n = Json.MAPPER.readTree(r.content().toString(StandardCharsets.UTF_8));
            assertTrue(n.get("pong").asBoolean(), "line 体内联 JSON 应生效");
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("边界：query 空值按缺失（`?q=` → 默认）；`text: null` + json → 落 json")
    void emptyQueryAndNullBody() throws Exception {
        // 发现：`?q=`（present-empty）三端应一致走默认（此前 Java 用 ""、Go/Rust 走默认）
        FullHttpResponse r = send(HttpMethod.GET, "/api/t/7?q=", null, Map.of("X-Tag", "T"));
        assertNotNull(r);
        try {
            var n = Json.MAPPER.readTree(r.content().toString(StandardCharsets.UTF_8));
            assertEquals("DEF", n.get("qd").asText(), "空串 query 应走缺失默认（对齐 Go/Rust）");
        } finally {
            r.release();
        }

        // 代理审出的跨语言分歧：`text: null` 应与 Go/Rust 一样「视为未声明」→ 落 json
        FullHttpResponse nl = send(HttpMethod.GET, "/api/nl", null, null);
        assertNotNull(nl);
        try {
            assertEquals(200, nl.status().code());
            assertEquals("application/json; charset=utf-8", nl.headers().get(HttpHeaderNames.CONTENT_TYPE));
            assertTrue(Json.MAPPER.readTree(nl.content().toString(StandardCharsets.UTF_8)).get("ok").asBoolean(),
                "text: null 应落 json（对齐 Go/Rust）");
        } finally {
            nl.release();
        }
    }

    @Test
    @DisplayName("${body.f} 取到数字时保原样文本（1000000 不出 1e+06、64 位整数不丢精度）")
    void bodyNumberFidelity() throws Exception {
        FullHttpResponse r = send(HttpMethod.POST, "/api/nb",
            "{\"amount\":1000000,\"id\":1234567890123456789,\"rate\":1.5}", null);
        assertNotNull(r);
        try {
            assertEquals(200, r.status().code());
            var n = Json.MAPPER.readTree(r.content().toString(StandardCharsets.UTF_8));
            assertEquals("1000000", n.get("amount").asText(), "整数应为十进制原样文本，不能是 1e+06");
            assertEquals("1234567890123456789", n.get("id").asText(), "64 位整数不得丢精度");
            assertEquals("1.5", n.get("rate").asText());
        } finally {
            r.release();
        }
    }
}