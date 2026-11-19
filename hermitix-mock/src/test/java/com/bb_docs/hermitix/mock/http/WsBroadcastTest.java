package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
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
 * WS 主动推送集成测试（M08 补完）：**同组扇出**——客户端 A 发消息，脚本
 * {@code request.wsBroadcast().broadcast(...)} 推给本组全部 WS 会话（含 B）。
 * 无客户端安全返回 0；断连摘除；组重建清表。
 */
class WsBroadcastTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private Metrics metrics;
    private com.bb_docs.hermitix.mock.server.base.Group group;
    private EmbeddedChannel channelA;
    private EmbeddedChannel channelB;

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
            // 逐消息脚本：广播给本组全部 WS 会话（扇出），并回执发送者
            entry(zos, "quotes/main.groovy", """
                void execute(request, response) {
                    def msg = request.getPayloadText()
                    def sent = request.wsBroadcast.broadcast("FANOUT:" + msg)
                    response.setPayloadText("sub-ok:" + sent)
                }
                """);
        }
        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        group = engine.allGroups().isEmpty() ? null : engine.allGroups().get(0);
        assertNotNull(group, "应至少注册一个组");
    }

    @AfterEach
    void tearDown() {
        if (channelA != null) {
            channelA.finishAndReleaseAll();
        }
        if (channelB != null) {
            channelB.finishAndReleaseAll();
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    /** 新建一条已握手的 WS 连接（同组）。 */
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
        // 尾部收集器：诊断帧是否穿过 WsTradingHandler（到 Tail = 被它放过）
        ch.pipeline().addLast(new io.netty.channel.ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(io.netty.channel.ChannelHandlerContext ctx, Object msg) {
                tailSeen.add(msg.getClass().getSimpleName());
                io.netty.util.ReferenceCountUtil.release(msg);
            }
        });
        drain(ch);
        return ch;
    }

    /** 诊断：透传到 Tail 的帧类型。 */
    private final java.util.List<String> tailSeen = new java.util.ArrayList<>();

    private static ByteBuf encode(io.netty.handler.codec.http.FullHttpRequest req) {
        EmbeddedChannel enc = new EmbeddedChannel(new io.netty.handler.codec.http.HttpRequestEncoder());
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

    private static RequestContext req() {
        return new AbstractRequestContext(new byte[0], "ws") {
            @Override
            public String getProtocol() {
                return "http";
            }

            @Override
            public java.util.Map<String, java.util.List<String>> getHeaders() {
                return java.util.Map.of();
            }
        };
    }

    @Test
    @DisplayName("同组扇出：脚本 broadcast → 本组全部 WS 会话收到帧（直调脚本，聚焦广播闭环）")
    void fanoutToGroupClients() throws Exception {
        channelA = newWsClient();
        channelB = newWsClient();
        assertEquals(2, group.wsSessions().clientCount(), "两个握手应注册 2 个客户端");

        // 直调 quotes 交易的脚本（真 Groovy 编译）——广播闭环：A、B 都收到 FANOUT 帧
        Transaction quotes = group.transactions.get("quotes");
        assertNotNull(quotes, "quotes 交易应已注册");
        quotes.execute(req(), new AbstractResponseContext() { });

        String a1 = awaitText(channelA, 3000);
        assertTrue(a1 != null && a1.startsWith("FANOUT:"), "A 应收到广播帧: " + a1);
        String b1 = awaitText(channelB, 3000);
        assertTrue(b1 != null && b1.startsWith("FANOUT:"), "B 应收到广播帧（同组扇出）: " + b1);
    }

    @Test
    @DisplayName("无客户端时广播返回 0（不报错）")
    void broadcastWithoutClientsReturnsZero() {
        assertEquals(0, group.wsSessions().broadcast("nobody"), "无客户端广播应安全返回 0");
    }

    @Test
    @DisplayName("断连摘除：客户端断开后不再收到推送（clientCount 归零）")
    void disconnectRemovesClient() throws Exception {
        channelA = newWsClient();
        assertEquals(1, group.wsSessions().clientCount());

        channelA.close();   // 触发 WsTradingHandler.channelInactive → unregister
        channelA.runPendingTasks();
        assertEquals(0, group.wsSessions().clientCount(), "断连后应摘除");
    }

    @Test
    @DisplayName("组重建清表：close 后 clientCount 归零（连接不关）")
    void groupRebuildClearsRegistry() throws Exception {
        channelA = newWsClient();
        assertEquals(1, group.wsSessions().clientCount());
        group.close();
        assertEquals(0, group.wsSessions().clientCount(), "组重建/卸载应清表");
    }

    private String awaitText(EmbeddedChannel ch, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ch.runPendingTasks();
            Object out = ch.readOutbound();
            if (out instanceof TextWebSocketFrame f) {
                String text = f.text();
                f.release();
                return text;
            }
            if (out instanceof ByteBuf frame) {
                // 经 wsencoder 编码的帧字节：0x81(FIN+Text) + 7位长度 + payload（服务端帧不掩码）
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

    /** 服务端→客户端的 unmasked 文本帧解码（0x81 + 7 位长度 + payload）。 */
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

    /** 客户端→服务端的 masked 文本帧（RFC 6455：客户端帧必须带掩码）。 */
    private static ByteBuf textFrameMasked(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(0x81);
        assertTrue(payload.length < 126, "测试消息应短帧");
        buf.writeByte(0x80 | payload.length);
        byte[] mask = {0x11, 0x22, 0x33, 0x44};
        buf.writeBytes(mask);
        for (int i = 0; i < payload.length; i++) {
            buf.writeByte(payload[i] ^ mask[i % 4]);
        }
        return buf;
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
