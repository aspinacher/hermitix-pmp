package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link HttpServerHandler} 层单测（H-4，《挡板运行时/01》§7「无 Handler 层单测」）：
 * 走真实 {@link EmbeddedChannel} + 真实引擎，钉住**未匹配 404** 与**匹配后异步回包 200**两条口径。
 *
 * <p>此前这层只靠集成/e2e 间接覆盖；单测能更快定位 Handler 自身的回归（路由缺失误报 404、
 * 回包状态码/正文、异步写回）。
 */
class HttpServerHandlerTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        writeDemoZip("v1");

        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        channel = new EmbeddedChannel(new HttpServerHandler(engine, executor, new Metrics("test", "test", "0")));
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

    @Test
    @DisplayName("未匹配路由：同步回 404 JSON")
    void unmatchedRouteReturns404() {
        channel.writeInbound(get("/api/does-not-exist"));

        FullHttpResponse resp = channel.readOutbound();
        assertNotNull(resp, "应写回响应");
        assertEquals(HttpResponseStatus.NOT_FOUND, resp.status());
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("未找到匹配的交易"), "应带可读错误: " + body);
    }

    @Test
    @DisplayName("匹配路由：脚本在业务线程池执行，异步回包 200 + 脚本正文")
    void matchedRouteReturnsScriptBody() throws Exception {
        channel.writeInbound(get("/api/demo"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp, "应在超时内写回响应（脚本异步执行）");
        assertEquals(HttpResponseStatus.OK, resp.status());
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("v1"), "应回脚本正文: " + body);
    }

    @Test
    @DisplayName("查询参数：?q=... 到达脚本（request.getQueryParam）")
    void queryParamReachesScript() throws Exception {
        channel.writeInbound(get("/api/demo?q=hello"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("hello"), "脚本应读到查询参数: " + body);
    }

    @Test
    @DisplayName("脚本抛异常：回 500，正文含执行失败")
    void scriptThrows_returns500() throws Exception {
        channel.writeInbound(get("/api/boom"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp, "异常也应写回响应（onError 回调）");
        assertEquals(HttpResponseStatus.INTERNAL_SERVER_ERROR, resp.status());
        assertTrue(resp.content().toString(StandardCharsets.UTF_8).contains("交易执行失败"),
            "应回执行失败 JSON: " + resp.content().toString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("脚本设保留头 Content-Length 被忽略：以实际体长为准")
    void reservedContentLengthIgnored() throws Exception {
        channel.writeInbound(get("/api/hdr"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertEquals("short", resp.content().toString(StandardCharsets.UTF_8));
        assertEquals(5, Integer.parseInt(resp.headers().get("Content-Length")),
            "Content-Length 应为实际体长，而非脚本设的 99999");
    }

    @Test
    @DisplayName("脚本设非法响应头（值含换行）被丢弃，不写入响应（防 HTTP 响应拆分）")
    void illegalResponseHeaderDropped() throws Exception {
        channel.writeInbound(get("/api/demo"));   // 该脚本设了 X-Bad: "a\nb"

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertNull(resp.headers().get("X-Bad"),
            "值含换行的非法头应被丢弃（防 HTTP 响应拆分）");
    }

    @Test
    @DisplayName("脚本设非法 Content-Type（含换行）⇒ 丢弃，不写入响应（防响应拆分）")
    void illegalContentTypeDropped() throws Exception {
        channel.writeInbound(get("/api/badct"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertNull(resp.headers().get("Content-Type"), "含换行的非法 Content-Type 应被丢弃");
        assertNull(resp.headers().get("X-Inject"), "更不得借非法值注入额外头");
    }

    @Test
    @DisplayName("HTTP pipeline 装配：decoder/encoder/expect/aggregator/handler 就位")
    void configurePipelineWiresHandlers() {
        EmbeddedChannel ch = new EmbeddedChannel();
        new HttpServerBootstrap(0, engine, null, null, 1024, executor,
            new Metrics("test", "test", "0")).configurePipeline(ch.pipeline());
        try {
            assertNotNull(ch.pipeline().get(io.netty.handler.codec.http.HttpRequestDecoder.class), "缺 decoder");
            assertNotNull(ch.pipeline().get(io.netty.handler.codec.http.HttpResponseEncoder.class), "缺 encoder");
            assertNotNull(ch.pipeline().get(io.netty.handler.codec.http.HttpServerExpectContinueHandler.class),
                "缺 100-continue 处理器");
            assertNotNull(ch.pipeline().get(io.netty.handler.codec.http.HttpObjectAggregator.class), "缺聚合器");
            assertNotNull(ch.pipeline().get(HttpServerHandler.class), "缺业务处理器");
        } finally {
            ch.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("脚本队列已满：回 503（不占事件线程等待）")
    void queueFullReturns503() throws Exception {
        ScriptExecutor tiny = new ScriptExecutor(1, 0, 5000);   // 队列容量 0 ⇒ 第二个并发提交被拒
        EmbeddedChannel ch = new EmbeddedChannel(new HttpServerHandler(engine, tiny, new Metrics("test", "test", "0")));
        try {
            ch.writeInbound(get("/api/slow"));   // 占住唯一业务线程
            ch.writeInbound(get("/api/slow"));   // 立即被拒 → 503

            FullHttpResponse resp = null;
            long deadline = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < deadline) {
                ch.runPendingTasks();
                Object out = ch.readOutbound();
                if (out instanceof FullHttpResponse r) {
                    resp = r;
                    break;
                }
                if (out != null) {
                    io.netty.util.ReferenceCountUtil.release(out);
                }
                Thread.sleep(20);
            }
            assertNotNull(resp, "应在超时内写回响应");
            assertEquals(HttpResponseStatus.SERVICE_UNAVAILABLE, resp.status(),
                "队列满应回 503: " + resp.status());
        } finally {
            tiny.shutdown();
            ch.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("保留头（Connection/Transfer-Encoding）与 null 值头被忽略")
    void reservedAndNullHeadersIgnored() throws Exception {
        channel.writeInbound(get("/api/res"));

        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertEquals("ok", resp.content().toString(StandardCharsets.UTF_8));
        assertNull(resp.headers().get("Transfer-Encoding"), "脚本设的 Transfer-Encoding 应被忽略");
        assertNull(resp.headers().get("X-Null"), "null 值头应被忽略");
        assertNotEquals("upgrade", resp.headers().get("Connection"), "Connection 由服务端掌管，脚本值应被忽略");
    }

    // ===== 辅助 =====

    private static FullHttpRequest get(String path) {
        return new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, path);
    }

    /** 轮询读 outbound（脚本在别的线程写回），最长等待 timeoutMs。 */
    private FullHttpResponse awaitOutbound(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof FullHttpResponse r) {
                return r;
            }
            if (out != null) {
                // 非响应出站消息（本项目不会出现）——释放并继续
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return null;
    }

    private void writeDemoZip(String marker) throws IOException {
        Path zip = scriptRoot.resolve("demo.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "demo/transaction.yaml",
                "method: GET\npath: /api/demo\nmain: main.groovy\nentry: execute");
            entry(zos, "demo/main.groovy",
                "void execute(request, response) { "
                    + "response.setHeader('X-Bad', 'a\\nb'); "              // 值含换行——非法响应头
                    + "response.json([marker: '" + marker
                    + "', q: request.getQueryParam('q')]) }");
            // 抛异常的交易：验证 onError 回调 → 500
            entry(zos, "boom/transaction.yaml",
                "method: GET\npath: /api/boom\nmain: main.groovy\nentry: execute");
            entry(zos, "boom/main.groovy",
                "void execute(request, response) { throw new RuntimeException('boom-expected') }");
            // 设保留头（Content-Length）的交易：验证服务端以实际体长为准
            entry(zos, "hdr/transaction.yaml",
                "method: GET\npath: /api/hdr\nmain: main.groovy\nentry: execute");
            entry(zos, "hdr/main.groovy",
                "void execute(request, response) { "
                    + "response.setHeader('Content-Length', '99999'); "
                    + "response.text('short') }");
            // 设非法 Content-Type（值含换行）的交易：验证被丢弃、不注入额外头
            entry(zos, "badct/transaction.yaml",
                "method: GET\npath: /api/badct\nmain: main.groovy\nentry: execute");
            entry(zos, "badct/main.groovy",
                "void execute(request, response) { "
                    + "response.setPayloadText('ok'); "
                    + "response.setHeader('Content-Type', 'text/plain\\nX-Inject: y') }");
            // 慢交易：占住业务线程，用于验证队列满回 503
            entry(zos, "slow/transaction.yaml",
                "method: GET\npath: /api/slow\nmain: main.groovy\nentry: execute");
            entry(zos, "slow/main.groovy",
                "void execute(request, response) { Thread.sleep(500); response.text('slow') }");
            // 设保留头 + null 值头的交易：验证被忽略
            entry(zos, "res/transaction.yaml",
                "method: GET\npath: /api/res\nmain: main.groovy\nentry: execute");
            entry(zos, "res/main.groovy",
                "void execute(request, response) { "
                    + "response.setHeader('Connection', 'upgrade'); "
                    + "response.setHeader('Transfer-Encoding', 'chunked'); "
                    + "response.setHeader('X-Null', null); "
                    + "response.text('ok') }");
        }
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
