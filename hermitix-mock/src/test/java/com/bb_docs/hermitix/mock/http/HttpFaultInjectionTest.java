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
 * HTTP 故障注入集成测试（M05）：EmbeddedChannel + 真实引擎（基建同 {@code HttpServerHandlerTest}）。
 * 钉住：命中回故障响应（跳过脚本）、every 交替（可复现）、指标可见。
 */
class HttpFaultInjectionTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;
    private Metrics metrics;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        writeFaultZip();

        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        channel = new EmbeddedChannel(new HttpServerHandler(engine, executor, metrics));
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
    @DisplayName("every=1：恒回故障响应（503 + 故障体），脚本不执行")
    void alwaysFiresReturnsFaultResponse() {
        channel.writeInbound(get("/api/pay"));
        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertEquals(HttpResponseStatus.SERVICE_UNAVAILABLE, resp.status());
        assertEquals("down", resp.content().toString(StandardCharsets.UTF_8));
        assertEquals(1, metrics.faults(), "命中应记入指标");
        assertTrue(metrics.toPrometheus().contains("hermitix_fault_injected_total"),
            "/metrics 应出现故障注入序列");
    }

    @Test
    @DisplayName("every=2：第 1/3 次走脚本、第 2 次故障——确定性交替，可复现")
    void everyTwoAlternates() {
        channel.writeInbound(get("/api/alt"));
        FullHttpResponse first = awaitOutbound(3000);
        assertNotNull(first);
        assertEquals(HttpResponseStatus.OK, first.status());
        assertEquals("normal", first.content().toString(StandardCharsets.UTF_8));

        channel.writeInbound(get("/api/alt"));
        FullHttpResponse second = awaitOutbound(3000);
        assertNotNull(second);
        assertEquals(HttpResponseStatus.SERVICE_UNAVAILABLE, second.status());
        assertEquals("down", second.content().toString(StandardCharsets.UTF_8));

        channel.writeInbound(get("/api/alt"));
        FullHttpResponse third = awaitOutbound(3000);
        assertNotNull(third);
        assertEquals(HttpResponseStatus.OK, third.status(), "第 3 次应恢复正常（every=2）");
        assertEquals(1, metrics.faults(), "三次请求恰命中一次");
    }

    @Test
    @DisplayName("fault.http 支持 json 体（与 response: 节同构，复用声明式渲染）")
    void faultBodySupportsJson() {
        channel.writeInbound(get("/api/json-fault"));
        FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp);
        assertEquals(HttpResponseStatus.INTERNAL_SERVER_ERROR, resp.status());
        assertTrue(resp.content().toString(StandardCharsets.UTF_8).contains("DOWN"),
            "故障体应为渲染后的 JSON: " + resp.content().toString(StandardCharsets.UTF_8));
    }

    // ===== 辅助（与 HttpServerHandlerTest 同款） =====

    private static FullHttpRequest get(String path) {
        return new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, path);
    }

    private FullHttpResponse awaitOutbound(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof FullHttpResponse r) {
                return r;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    private void writeFaultZip() throws IOException {
        Path zip = scriptRoot.resolve("faultdemo.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "pay/transaction.yaml",
                "method: GET\npath: /api/pay\nmain: main.groovy\nentry: execute\n"
                    + "fault:\n  every: 1\n  http:\n    status: 503\n    text: down");
            entry(zos, "pay/main.groovy",
                "void execute(request, response) { response.text('normal') }");

            entry(zos, "alt/transaction.yaml",
                "method: GET\npath: /api/alt\nmain: main.groovy\nentry: execute\n"
                    + "fault:\n  every: 2\n  http:\n    status: 503\n    text: down");
            entry(zos, "alt/main.groovy",
                "void execute(request, response) { response.text('normal') }");

            entry(zos, "jfault/transaction.yaml",
                "method: GET\npath: /api/json-fault\nmain: main.groovy\nentry: execute\n"
                    + "fault:\n  http:\n    status: 500\n    json:\n      code: DOWN");
            entry(zos, "jfault/main.groovy",
                "void execute(request, response) { response.text('normal') }");
        }
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
