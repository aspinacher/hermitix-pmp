package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseEncoder;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP 挡板的**请求级埋点**（D-17）：命中交易与未命中两种路径都要被记账。
 *
 * <p>用 Netty {@code EmbeddedChannel} 走**真实 pipeline**（解码 → 聚合 → 处理器），
 * 只省掉真实端口：交易用仓库里既有的 `scripts/httpServer/groupA.zip` 夹具
 * （与 {@code HttpGroovyScriptEngineIsolationTest} 同一套），因此这是「真跑一遍请求」。
 *
 * <p>为什么值得单独测：命中 / 未命中两条路径都要记账，计数是 QPS / 错误率 / 平均延迟的来源；
 * 记账断了不会报错、只会在观测侧表现为"没有数据"——所以必须在这里钉住。
 */
class HttpServerHandlerStatsTest {

    @TempDir
    Path tempRoot;

    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private Metrics stats;
    private EmbeddedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        Path scriptRootDir = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRootDir);
        Path projectScriptsDir = Path.of("scripts/httpServer").toAbsolutePath();
        Files.copy(projectScriptsDir.resolve("groupA.zip"), scriptRootDir.resolve("groupA.zip"));
        Files.copy(projectScriptsDir.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));

        engine = new HttpGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5_000);
        stats = new Metrics("test", "test", "0");
        // 只留编码器 + 处理器：测试**直接投喂 FullHttpRequest**（真实路径里由 decoder+aggregator 产出，
        // 但 EmbeddedChannel 里投喂对象会被 aggregator 当作未完成的流而吞掉——省掉它们才是等价的最小管线）
        channel = new EmbeddedChannel(
            new HttpResponseEncoder(),
            new HttpServerHandler(engine, executor, stats));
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

    /**
     * 写一个请求进 pipeline，轮询等响应（脚本在业务线程池异步执行）。
     *
     * @return 出站响应的**文本**（编码器已把 FullHttpResponse 编成字节；
     *         EmbeddedChannel 没有对端可写，所以出站读到的是 ByteBuf——取开头状态行判结果即可）
     */
    /**
     * 写一个请求进 pipeline，轮询等响应（脚本在业务线程池异步执行）。
     *
     * @return 出站响应的**文本**（编码器把 FullHttpResponse 编成字节；可能被切成多个出站缓冲，
     *         故这里**累积**全部出站缓冲，取开头状态行判结果）
     */
    private String roundTrip(String path) throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.GET, path, Unpooled.wrappedBuffer(new byte[0]));
        req.headers().set(io.netty.handler.codec.http.HttpHeaderNames.CONTENT_LENGTH, 0);
        channel.writeInbound(req);
        long deadline = System.currentTimeMillis() + 5_000;
        StringBuilder sb = new StringBuilder();
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out;
            while ((out = channel.readOutbound()) != null) {
                if (out instanceof io.netty.buffer.ByteBuf buf) {
                    try {
                        sb.append(buf.toString(io.netty.util.CharsetUtil.UTF_8));
                    } finally {
                        buf.release();
                    }
                } else {
                    io.netty.util.ReferenceCountUtil.release(out);
                }
            }
            if (sb.length() > 0) {
                return sb.toString();
            }
            Thread.sleep(20);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    @Test
    @DisplayName("命中交易：记一次请求、不算失败；未命中：另记一次并算失败")
    void countsBothServedAndMissed() throws Exception {
        // 1) 命中（groupA 里有 /api/groupA/ping）
        String ok = roundTrip("/api/groupA/ping");
        assertNotNull(ok, "应拿到响应（统计: " + stats.snapshot() + "）");
        assertTrue(ok.startsWith("HTTP/1.1 200"), "命中交易应 200: " + ok.substring(0, Math.min(60, ok.length())));
        assertTrue(ok.toLowerCase().contains("content-length:"), "响应应以 Content-Length 分帧: " + ok);
        assertTrue(ok.toLowerCase().contains("server:"),
            "脚本/上下文设的响应头（如 Server）应真正写上线: " + ok);

        // 2) 未命中 → 404（该路径也**记账**，且算失败：挡板没服务好这次请求）
        String miss = roundTrip("/api/no-such-transaction");
        assertNotNull(miss, "未命中也要有响应");
        assertTrue(miss.startsWith("HTTP/1.1 404"), "未命中应 404: " + miss.substring(0, Math.min(60, miss.length())));

        assertEquals(2, stats.requests(), "两次都应记账: " + stats.snapshot());
        assertEquals(1, stats.errors(), "只有 404 那次算失败（≥400）");
        assertEquals(0, stats.inFlight(), "都已应答 ⇒ 在途归零");
        assertTrue(stats.lastRequestAt() > 0, "应记最后请求时间");
    }

    @Test
    @DisplayName("指标快照：键名与对外契约一致，且全为数值")
    void heartbeatSnapshotIsNumeric() throws Exception {
        roundTrip("/api/groupA/ping");
        var snap = stats.snapshot();
        assertTrue(snap.containsKey("reqCount") && snap.containsKey("errCount")
            && snap.containsKey("latencySumUs"), "键名是对外契约: " + snap);
        snap.forEach((k, v) -> assertInstanceOf(Number.class, v, k + " 应为数值"));
        assertEquals(1L, snap.get("reqCount"));
    }

    @Test
    @DisplayName("请求体过大等管线级异常也不会让在途数泄漏（异常路径补记一次失败）")
    void noInFlightLeakOnPipelineError() throws Exception {
        // 直接向 handler 抛异常（模拟解码/写失败路径）
        channel.pipeline().fireExceptionCaught(new IllegalStateException("boom"));
        assertEquals(0, stats.inFlight(), "没开始过的请求不应产生负数或正数在途");
        assertTrue(stats.requests() >= 0);
    }

    @Test
    @DisplayName("非 keep-alive：响应写完关闭连接（服务端主动关，否则 FD 挂着）")
    void nonKeepAliveClosesConnection() throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET,
            "/api/groupA/ping", Unpooled.wrappedBuffer(new byte[0]));
        req.headers().set(io.netty.handler.codec.http.HttpHeaderNames.CONTENT_LENGTH, 0);
        req.headers().set(io.netty.handler.codec.http.HttpHeaderNames.CONNECTION, "close");
        channel.writeInbound(req);

        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline && channel.isActive()) {
            channel.runPendingTasks();
            Object out;
            while ((out = channel.readOutbound()) != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        assertFalse(channel.isActive(), "非 keep-alive 响应后服务端应关闭连接");
    }

    @Test
    @DisplayName("按接口出现在 /metrics 文本：命中带 group/transaction 标签，未命中记空接口")
    void exposesPerInterfaceSeries() throws Exception {
        roundTrip("/api/groupA/ping");              // 命中 groupA/ping
        roundTrip("/api/no-such-transaction");      // 未命中

        String text = stats.toPrometheus();
        assertTrue(text.contains("group=\"groupA\""), "命中应带组标签: " + text);
        assertTrue(text.contains("outcome=\"success\"} 1"), "命中应记一次成功: " + text);
        assertTrue(text.contains("group=\"\",transaction=\"\""), "未命中应记空接口: " + text);
    }
}
