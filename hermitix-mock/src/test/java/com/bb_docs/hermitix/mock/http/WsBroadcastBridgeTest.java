package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpResponseDecoder;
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
 * M08 跨进程事件总线测试：`POST /__ws/broadcast/{组}` → 该组 WS 客户端收到消息。
 *
 * <p>形态：JOB 脚本（jobServer 进程）用 stdlib/curl 把消息 POST 到 httpServer 的
 * 内部端点，扇出给**该交易组**当前 WS 会话——补齐「JOB 与 httpServer 进程互斥 ⇒
 * 定时推送需跨进程」的缺口（同进程内仍走脚本 {@code request.wsBroadcast}）。
 *
 * <p>测试形态：一条 channel 握手 WS（应用侧），**另一条** channel 发 POST
 * （模拟跨进程的 jobServer/curl）——组内扇出终点一致，路径与真实部署同构。
 */
class WsBroadcastBridgeTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private Metrics metrics;
    private String groupName;
    private EmbeddedChannel wsClient;
    private EmbeddedChannel poster;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        Path zip = scriptRoot.resolve("wsb.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "quotes/transaction.yaml", """
                method: GET
                path: /ws/quotes
                websocket: true
                main: main.groovy
                entry: execute
                """);
            entry(zos, "quotes/main.groovy", "void execute(request, response) { }");
        }
        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        groupName = engine.allGroups().get(0).name;
        assertNotNull(groupName, "应注册 wsb 组");
    }

    @AfterEach
    void tearDown() {
        if (wsClient != null) {
            wsClient.finishAndReleaseAll();
        }
        if (poster != null) {
            poster.finishAndReleaseAll();
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("POST /__ws/broadcast/{组} → 握手过的 WS 客户端收到消息（JOB 定时推送闭环）")
    void postBridgeDeliversToWsClient() throws Exception {
        wsClient = newWsClient();

        // 另一条连接 POST（**模拟 jobServer/curl 的跨进程调用**）
        poster = post("/__ws/broadcast/" + groupName, "BRIDGE|CNY=7.24");

        io.netty.handler.codec.http.FullHttpResponse resp = readResponse(poster);
        assertNotNull(resp, "广播端点应回响应");
        assertEquals(200, resp.status().code(), "应回 200");
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"delivered\":1"), "应送达 1 个 WS 客户端: " + body);

        // WS 客户端应收到跨进程推送的帧
        String text = awaitText(wsClient, 3000);
        assertEquals("BRIDGE|CNY=7.24", text);
    }

    @Test
    @DisplayName("组不存在：delivered=0 但仍回 200（没人在听不是发送方错误）")
    void unknownGroupReturnsZero() throws Exception {
        wsClient = newWsClient();
        poster = post("/__ws/broadcast/no-such-group", "x");
        io.netty.handler.codec.http.FullHttpResponse resp = readResponse(poster);
        assertEquals(200, resp.status().code());
        assertTrue(resp.content().toString(StandardCharsets.UTF_8).contains("\"delivered\":0"));
    }

    // ===== 工具方法（形态同 WsBroadcastTest） =====

    private EmbeddedChannel newWsClient() throws InterruptedException {
        EmbeddedChannel ch = new EmbeddedChannel(
            new HttpServerCodec(),
            new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
        DefaultFullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/ws/quotes");
        req.headers().set(HttpHeaderNames.UPGRADE, "websocket");
        req.headers().set(HttpHeaderNames.CONNECTION, "Upgrade");
        req.headers().set(HttpHeaderNames.SEC_WEBSOCKET_KEY, "x3JJHMbDL1EzLkh9GBhXDw==");
        req.headers().set(HttpHeaderNames.SEC_WEBSOCKET_VERSION, "13");
        req.headers().set(HttpHeaderNames.HOST, "localhost");
        ch.writeInbound(encode(req));
        long deadline = System.currentTimeMillis() + 3000;
        while (ch.pipeline().get(WsTradingHandler.class) == null
                && System.currentTimeMillis() < deadline) {
            ch.runPendingTasks();
            Thread.sleep(20);
        }
        assertNotNull(ch.pipeline().get(WsTradingHandler.class), "WS 处理器应挂上（握手应完成）");
        drain(ch);
        return ch;
    }

    /** POST 请求（body=text），供桥接测试发广播——返回该 channel（用 readResponse 读响应）。 */
    private EmbeddedChannel post(String uri, String text) {
        EmbeddedChannel ch = new EmbeddedChannel(
            new HttpServerCodec(),
            new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
        ByteBuf body = Unpooled.wrappedBuffer(text.getBytes(StandardCharsets.UTF_8));
        DefaultFullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.POST, uri, body);
        req.headers().set(HttpHeaderNames.HOST, "localhost");
        req.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.readableBytes());
        ch.writeInbound(encode(req));
        ch.runPendingTasks();
        return ch;
    }

    /** 读 HTTP 响应（出站是编码字节——二次解码还原）。 */
    private static io.netty.handler.codec.http.FullHttpResponse readResponse(EmbeddedChannel ch) {
        ch.runPendingTasks();
        Object out = ch.readOutbound();
        if (!(out instanceof ByteBuf encoded)) {
            return null;
        }
        EmbeddedChannel dec = new EmbeddedChannel(new HttpResponseDecoder(),
            new HttpObjectAggregator(65536));
        Object resp = null;
        try {
            dec.writeInbound(encoded.retain());
            dec.runPendingTasks();
            resp = dec.readInbound();
        } finally {
            try {
                dec.finishAndReleaseAll();
            } catch (Exception ignored) {
            }
        }
        return resp instanceof io.netty.handler.codec.http.FullHttpResponse r ? r : null;
    }

    private static ByteBuf encode(io.netty.handler.codec.http.FullHttpRequest req) {
        EmbeddedChannel enc = new EmbeddedChannel(new HttpRequestEncoder());
        enc.writeOutbound(req);
        ByteBuf bytes = enc.readOutbound();
        enc.finishAndReleaseAll();
        return bytes;
    }

    private static void drain(EmbeddedChannel ch) {
        Object o;
        while ((o = ch.readOutbound()) != null) {
            io.netty.util.ReferenceCountUtil.release(o);
        }
    }

    private String awaitText(EmbeddedChannel ch, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ch.runPendingTasks();
            Object out = ch.readOutbound();
            if (out instanceof TextWebSocketFrame f) {
                return f.text();
            }
            if (out instanceof ByteBuf frame) {
                String text = decodeServerText(frame);
                if (text != null) {
                    return text;
                }
                continue;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return "<null> pipeline=" + ch.pipeline().names() + " active=" + ch.isActive();
    }

    private static String decodeServerText(ByteBuf frame) {
        if (frame.readableBytes() < 2 || (frame.getByte(0) & 0x0F) != 0x1) {
            frame.release();
            return null;
        }
        int len = frame.getByte(1) & 0x7F;
        if (frame.readableBytes() < 2 + len) {
            frame.release();
            return null;
        }
        byte[] payload = new byte[len];
        frame.getBytes(2, payload);
        frame.release();
        return new String(payload, StandardCharsets.UTF_8);
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
