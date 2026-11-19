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
 * 全局响应延时（类 LoadRunner pacing，《05-声明式交易》§3.4）：基准 + 抖动；交易级 {@code delayMs} 优先。
 * 延时不阻塞事件线程（仅定时器调度），故此处也能验证「脚本交易照样被延时而不拖住处理」。
 */
class HttpResponseDelayTest {

    @TempDir
    Path tempRoot;

    private EmbeddedChannel channel;
    private ScriptExecutor executor;
    private HttpGroovyScriptEngine engine;

    private void start(int baseMs, int jitterMs) throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            put(zos, "ping/transaction.yaml", "method: GET\npath: /api/ping\nmain: main.groovy\nentry: execute\n");
            put(zos, "ping/main.groovy", "void execute(a, b) {}\n");
            put(zos, "slow/transaction.yaml", "method: GET\npath: /api/slow\nresponse:\n  delayMs: 200\n  text: slow\n");
        }
        engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(2, 100, 5000);
        channel = new EmbeddedChannel(new HttpServerHandler(
            engine, executor, new Metrics("test", "test", "0"), baseMs, jitterMs));
    }

    private static void put(ZipOutputStream zos, String name, String body) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(body.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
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

    /** 发一个 GET，返回 [FullHttpResponse, 耗时ms]。 */
    private Object[] timedGet(String uri) throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri,
            Unpooled.EMPTY_BUFFER);
        req.headers().set(HttpHeaderNames.CONTENT_LENGTH, 0);
        long t0 = System.currentTimeMillis();
        channel.writeInbound(req);
        long deadline = t0 + 5000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof FullHttpResponse r) {
                return new Object[]{r, System.currentTimeMillis() - t0};
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(5);
        }
        return new Object[]{null, System.currentTimeMillis() - t0};
    }

    @Test
    @DisplayName("全局固定延时：脚本交易也被延 ~N ms")
    void fixedGlobalDelay() throws Exception {
        start(200, 0);
        Object[] res = timedGet("/api/ping");
        FullHttpResponse r = (FullHttpResponse) res[0];
        long elapsed = (long) res[1];
        assertNotNull(r, "应有响应");
        try {
            assertEquals(200, r.status().code());
            assertTrue(elapsed >= 180, "应延 ~200ms，实得 " + elapsed);
            assertTrue(elapsed < 1500, "不该远超预期，实得 " + elapsed);
        } finally {
            r.release();
        }
    }

    @Test
    @DisplayName("全局随机延时：落在 [base, base+jitter]")
    void randomGlobalDelay() throws Exception {
        start(100, 200);
        for (int i = 0; i < 3; i++) {
            Object[] res = timedGet("/api/ping");
            FullHttpResponse r = (FullHttpResponse) res[0];
            long elapsed = (long) res[1];
            assertNotNull(r, "应有响应");
            try {
                assertTrue(elapsed >= 90 && elapsed < 1200,
                    "延时应落在 [~100, ~300]ms（含调度余量），实得 " + elapsed);
            } finally {
                r.release();
            }
        }
    }

    @Test
    @DisplayName("交易级 delayMs 优先于全局延时")
    void txnDelayOverridesGlobal() throws Exception {
        start(1000, 0);                        // 全局 1s
        Object[] res = timedGet("/api/slow");  // 该交易 delayMs=200
        FullHttpResponse r = (FullHttpResponse) res[0];
        long elapsed = (long) res[1];
        assertNotNull(r, "应有响应");
        try {
            assertEquals(200, r.status().code());
            assertTrue(elapsed >= 180, "仍应按交易级 delayMs=200 延时，实得 " + elapsed);
            assertTrue(elapsed < 800, "交易级 delayMs 应**覆盖**全局 1000ms，实得 " + elapsed);
        } finally {
            r.release();
        }
    }
}
