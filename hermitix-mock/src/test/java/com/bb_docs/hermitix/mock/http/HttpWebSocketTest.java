package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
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
 * WebSocket 交易集成测试（M08）：**贴真 pipeline**（HttpServerCodec + aggregator + handler——
 * netty 握手要求 pipeline 存在 HTTP codec，裸 handler 会拒绝）。
 * 钉住：升级握手 101、逐消息执行脚本并回推、会话跨消息可见（M04 联动）、普通 GET 回 426。
 */
class HttpWebSocketTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;
    private Metrics metrics;
    /** 诊断：awaitHttp 最后见到的 outbound 形态（失败信息引用）。 */
    private String lastSeen = "<none>";

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        Path zip = scriptRoot.resolve("wsdemo.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "ws/transaction.yaml", """
                method: GET
                path: /ws/quotes
                websocket: true
                main: main.groovy
                entry: execute
                """);
            entry(zos, "ws/main.groovy", """
                void execute(request, response) {
                    def msg = request.getPayloadText()
                    def n = request.session.get("count") ?: "0"
                    request.session.put("count", String.valueOf(Integer.parseInt(n) + 1))
                    response.setPayloadText("echo:" + msg + ":" + n)
                }
                """);
            entry(zos, "plain/transaction.yaml",
                "method: GET\npath: /api/plain\nmain: main.groovy\nentry: execute");
            entry(zos, "plain/main.groovy", "void execute(request, response) { response.text('plain') }");
        }
        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        channel = new EmbeddedChannel(
            new HttpServerCodec(),
            new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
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

    /** 把请求对象经 HttpRequestEncoder 编为字节（贴真：codec 层收的是字节）。 */
    private static ByteBuf encodeRequest(io.netty.handler.codec.http.FullHttpRequest req) {
        EmbeddedChannel enc = new EmbeddedChannel(new HttpRequestEncoder());
        enc.writeOutbound(req);
        ByteBuf bytes = enc.readOutbound();
        enc.finishAndReleaseAll();
        return bytes;
    }

    /** 服务端回包字节 → 聚合解回（握手 101 为无体 DefaultHttpResponse；其余为聚合后的 Full）。 */
    private static io.netty.handler.codec.http.HttpResponse decodeResponse(ByteBuf bytes) {
        byte[] arr = new byte[bytes.readableBytes()];
        bytes.readBytes(arr);
        bytes.release();
        EmbeddedChannel dec = new EmbeddedChannel(
            new io.netty.handler.codec.http.HttpResponseDecoder(),
            new io.netty.handler.codec.http.HttpObjectAggregator(65536));
        dec.writeInbound(Unpooled.wrappedBuffer(arr));
        dec.runPendingTasks();
        Object o = dec.readInbound();
        dec.finishAndReleaseAll();
        return o instanceof io.netty.handler.codec.http.HttpResponse r ? r : null;
    }

    /** 客户端→服务端的 masked 文本帧（RFC 6455：客户端帧必须带掩码）。 */
    private static ByteBuf textFrameMasked(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(0x81);                          // FIN + Text
        assertTrue(payload.length < 126, "测试消息应短帧");
        buf.writeByte(0x80 | payload.length);         // MASK + 7 位长度
        byte[] mask = {0x11, 0x22, 0x33, 0x44};
        buf.writeBytes(mask);
        for (int i = 0; i < payload.length; i++) {
            buf.writeByte(payload[i] ^ mask[i % 4]);
        }
        return buf;
    }

    /** 服务端→客户端的 unmasked 文本帧解码（0x81 + 7 位长度 + payload）。 */
    private static String decodeServerText(ByteBuf frame) {
        assertEquals((byte) 0x81, frame.readByte(), "应为 FIN+Text 帧");
        int len = frame.readByte() & 0x7F;
        byte[] payload = new byte[len];
        frame.readBytes(payload);
        frame.release();
        return new String(payload, StandardCharsets.UTF_8);
    }

    private static DefaultFullHttpRequest get(String path) {
        return new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, path);
    }

    private static DefaultFullHttpRequest upgrade(String path) {
        DefaultFullHttpRequest req = get(path);
        req.headers().set(HttpHeaderNames.UPGRADE, "websocket");
        req.headers().set(HttpHeaderNames.CONNECTION, "Upgrade");
        req.headers().set(HttpHeaderNames.SEC_WEBSOCKET_KEY, "x3JJHMbDL1EzLkh9GBhXDw==");
        req.headers().set(HttpHeaderNames.SEC_WEBSOCKET_VERSION, "13");
        req.headers().set(HttpHeaderNames.HOST, "localhost");
        return req;
    }

    @Test
    @DisplayName("普通 GET 打 ws 交易 ⇒ 426 Upgrade Required（语义清晰，不静默当 HTTP 处理）")
    void plainGetGets426() throws InterruptedException {
        channel.writeInbound(encodeRequest(get("/ws/quotes")));
        var resp = (io.netty.handler.codec.http.FullHttpResponse) awaitHttp(3000);
        assertNotNull(resp, "426 响应应写出；lastSeen=" + lastSeen);
        assertEquals(HttpResponseStatus.UPGRADE_REQUIRED, resp.status());
        assertTrue(resp.content().toString(StandardCharsets.UTF_8).contains("WebSocket"));
    }

    @Test
    @DisplayName("升级握手完成（WS 编解码器+处理器就位）→ 逐消息执行脚本并回推；会话跨消息可见")
    void handshakeThenPerMessageScript() throws Exception {
        channel.writeInbound(encodeRequest(upgrade("/ws/quotes")));
        runUntil(() -> channel.pipeline().get(WsTradingHandler.class) != null, 3000);

        // 握手完成的判定：netty 已把 HTTP codec 换成 WS 编解码器 + WsTradingHandler 挂上
        assertNotNull(channel.pipeline().get(WsTradingHandler.class), "握手后应挂上 WS 处理器");
        assertNotNull(channel.pipeline().get("wsdecoder"), "应有 WS 帧解码器（netty 握手完成）");
        // 握手响应（101）的 outbound 形态受 netty 内部影响——排空队列，聚焦消息语义
        drainOutbound();

        channel.writeInbound(textFrameMasked("hello"));
        String first = awaitText(3000);
        assertEquals("echo:hello:0", first);

        channel.writeInbound(textFrameMasked("world"));
        String second = awaitText(3000);
        assertEquals("echo:world:1", second, "会话跨消息可见（同一连接内状态）");

        assertTrue(metrics.requests() >= 3, "升级 + 两条消息应各记一次指标，实得 " + metrics.requests());
    }

    /** 轮询等待条件成立（握手/注册类异步动作）。 */
    private void runUntil(java.util.function.BooleanSupplier cond, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Thread.sleep(20);
        }
    }

    /** 排空 outbound 队列（release 全部）。 */
    private void drainOutbound() {
        Object o;
        while ((o = channel.readOutbound()) != null) {
            io.netty.util.ReferenceCountUtil.release(o);
        }
    }

    @Test
    @DisplayName("非 ws 交易不受影响：普通 GET 照常脚本应答")
    void plainTransactionUnaffected() throws InterruptedException {
        channel.writeInbound(encodeRequest(get("/api/plain")));
        var resp = (io.netty.handler.codec.http.FullHttpResponse) awaitHttp(3000);
        assertNotNull(resp);
        assertEquals(HttpResponseStatus.OK, resp.status());
        assertEquals("plain", resp.content().toString(StandardCharsets.UTF_8));
    }

    private io.netty.handler.codec.http.HttpResponse awaitHttp(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof ByteBuf bytes && bytes.readableBytes() > 0) {
                lastSeen = "ByteBuf(" + bytes.readableBytes() + "B)=" + bytes.toString(StandardCharsets.UTF_8);
                io.netty.handler.codec.http.HttpResponse resp = decodeResponse(bytes);
                if (resp != null) {
                    return resp;
                }
            } else if (out instanceof io.netty.handler.codec.http.HttpResponse r) {
                lastSeen = "HttpResponse(" + r.status() + ")";
                return r;
            } else if (out != null) {
                lastSeen = String.valueOf(out.getClass().getSimpleName());
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return null;
    }

    private String awaitText(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof TextWebSocketFrame f) {
                String text = f.text();
                f.release();
                return text;
            }
            if (out instanceof ByteBuf bytes && bytes.readableBytes() > 1) {
                return decodeServerText(bytes);
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return null;
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
