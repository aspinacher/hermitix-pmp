package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpServerCodec;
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
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SSE 交易与主动推送测试（M14）：与 {@link WsBroadcastTest} 对称——
 * <ul>
 *   <li>交易注册位：{@code sse: true}；sse+websocket 同配 websocket 赢；sse+response 同配 sse 赢</li>
 *   <li>wire 格式：响应头 text/event-stream + Transfer-Encoding: chunked，事件以 chunk 分帧</li>
 *   <li>广播两条路：脚本 {@code request.sseBroadcast} 扇出 + 内部端点 {@code /__sse/broadcast/{组}}</li>
 *   <li>生命周期：无连接回 0、断连摘除、组重建清表</li>
 * </ul>
 *
 * <p>字节口径：outbound 全部累积后解析（**响应头与 chunk 体常落在不同 ByteBuf**，
 * 先消费头会丢掉 chunk 边界——第一版就这么错过一次）。
 */
class SseBroadcastTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private Metrics metrics;
    private com.bb_docs.hermitix.mock.server.base.Group group;
    private EmbeddedChannel sseA;
    private EmbeddedChannel sseB;
    private final StringBuilder rawA = new StringBuilder();
    private final StringBuilder rawB = new StringBuilder();

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        Path zip = scriptRoot.resolve("sse.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "quotes/transaction.yaml", """
                method: GET
                path: /sse/quotes
                sse: true
                main: main.groovy
                entry: execute
                """);
            // SSE 连接不执行脚本；此脚本仅供广播闭环直调（与 WS 测试同手法）
            entry(zos, "quotes/main.groovy", """
                void execute(request, response) {
                    def sent = request.sseBroadcast.broadcast("FANOUT:" + request.getPayloadText())
                    response.setPayloadText("sub-ok:" + sent)
                }
                """);
            // sse 与 websocket 同配 → websocket 赢（sse 被忽略）
            entry(zos, "both/transaction.yaml", """
                method: GET
                path: /sse/both
                sse: true
                websocket: true
                main: main.groovy
                entry: execute
                """);
            entry(zos, "both/main.groovy", """
                void execute(request, response) {
                    response.setPayloadText("both")
                }
                """);
            // sse 与声明式 response 同配 → sse 赢（response 节被忽略；注意 main+response 本就二选一）
            entry(zos, "decl/transaction.yaml", """
                method: GET
                path: /sse/decl
                sse: true
                response:
                  status: 200
                  body: fixed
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
        if (sseA != null) sseA.finishAndReleaseAll();
        if (sseB != null) sseB.finishAndReleaseAll();
        if (executor != null) executor.shutdown();
        if (engine != null) engine.close();
    }

    /** 新建一条 SSE 长连接（GET sse 交易 path——无 Upgrade 头，走挂起分支）。
     *  <p>累积缓冲由调用方传入：**不能用 `ch == sseB` 反查**——`sseB = newSseClient()`
     *  的赋值发生在方法返回之后，方法内部 ch 恒不等于 sseB（第一版就这么把两条连接
     *  的字节混进同一个缓冲）。
     */
    private EmbeddedChannel newSseClient(StringBuilder acc) {
        EmbeddedChannel ch = new EmbeddedChannel(
            new HttpServerCodec(),
            new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
        ch.writeInbound(encode(new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.GET, "/sse/quotes")));
        awaitHead(ch, acc);
        return ch;
    }

    /** 把 FullHttpRequest 编成 wire 字节。**必须显式设 Content-Length**：
     *  HttpRequestEncoder 不会替非 chunked 消息补该头，聚合器收不到长度就按空 body 聚合
     *  （症状：POST 带 body 却读到空串）。 */
    private static ByteBuf encode(io.netty.handler.codec.http.FullHttpRequest req) {
        io.netty.handler.codec.http.HttpUtil.setContentLength(req, req.content().readableBytes());
        EmbeddedChannel enc = new EmbeddedChannel(new HttpRequestEncoder());
        enc.writeOutbound(req);
        ByteBuf bytes = enc.readOutbound();
        enc.finishAndReleaseAll();
        return bytes;
    }

    /** 把 outbound 全量收进累积缓冲（不丢任何字节）。 */
    private static void pump(EmbeddedChannel ch, StringBuilder acc) {
        ch.runPendingTasks();
        Object o;
        while ((o = ch.readOutbound()) != null) {
            if (o instanceof ByteBuf buf) {
                acc.append(buf.toString(StandardCharsets.UTF_8));
                buf.release();
            } else {
                io.netty.util.ReferenceCountUtil.release(o);
            }
        }
    }

    /** 等响应头落地（chunked + text/event-stream）。 */
    private void awaitHead(EmbeddedChannel ch, StringBuilder acc) {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            pump(ch, acc);
            if (acc.toString().contains("event-stream")) return;
            try { Thread.sleep(20); } catch (InterruptedException ignored) { }
        }
        fail("SSE 响应头未落地: " + acc);
    }

    /** 先把 outbound 收进累积缓冲，再解出 chunked 体里的 SSE 事件文本（data: 行）。 */
    private static List<String> events(EmbeddedChannel ch, StringBuilder acc) {
        pump(ch, acc);
        List<String> result = new ArrayList<>();
        String raw = acc.toString();
        int head = raw.indexOf("\r\n\r\n");
        if (head < 0) return result;
        String body = raw.substring(head + 4);
        int i = 0;
        StringBuilder stream = new StringBuilder();
        while (i < body.length()) {
            int eol = body.indexOf("\r\n", i);
            if (eol < 0) break;
            int len;
            try {
                len = Integer.parseInt(body.substring(i, eol).trim(), 16);
            } catch (NumberFormatException ex) {
                break;                      // 尚未成帧（半个 chunk 头）
            }
            if (len == 0) break;            // terminating chunk
            if (eol + 2 + len > body.length()) break;
            stream.append(body, eol + 2, eol + 2 + len);
            i = eol + 2 + len + 2;
        }
        for (String frame : stream.toString().split("\n\n")) {
            String f = frame.trim();
            if (f.startsWith("data:")) result.add(f.substring(5).trim());
        }
        return result;
    }

    private static RequestContext req() {
        return new AbstractRequestContext(new byte[0], "sse") {
            @Override public String getProtocol() { return "http"; }
            @Override public java.util.Map<String, java.util.List<String>> getHeaders() {
                return java.util.Map.of();
            }
        };
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static HttpGroovyScriptEngine.HttpTransaction tx(com.bb_docs.hermitix.mock.server.base.Group g, String name) {
        Transaction t = g.transactions.get(name);
        assertNotNull(t, name + " 交易应已注册");
        return (HttpGroovyScriptEngine.HttpTransaction) t;
    }

    private static EmbeddedChannel newHttpChannel(HttpGroovyScriptEngine engine, ScriptExecutor executor,
                                                  Metrics metrics) {
        return new EmbeddedChannel(
            new HttpServerCodec(), new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
    }

    /** 读一条普通 HTTP 响应体（sendJson 走 FullHttpResponse，非 chunked）。 */
    private static String readHttpBody(EmbeddedChannel ch) {
        StringBuilder raw = new StringBuilder();
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            pump(ch, raw);
            int head = raw.indexOf("\r\n\r\n");
            if (head >= 0 && raw.substring(head + 4).contains("}")) {
                return raw.substring(head + 4);
            }
            try { Thread.sleep(20); } catch (InterruptedException ignored) { }
        }
        int head = raw.indexOf("\r\n\r\n");
        return head < 0 ? raw.toString() : raw.substring(head + 4);
    }

    @Test
    @DisplayName("注册位：sse 交易就绪；sse+websocket 同配 websocket 赢；sse+response 同配 sse 赢")
    void registrationFlags() {
        HttpGroovyScriptEngine.HttpTransaction quotes = tx(group, "quotes");
        assertTrue(quotes.isSse(), "sse: true 应登记");
        assertFalse(quotes.isWebSocket(), "sse 交易不应同时是 WS");

        HttpGroovyScriptEngine.HttpTransaction both = tx(group, "both");
        assertTrue(both.isWebSocket(), "sse 与 websocket 同配 → websocket 赢");
        assertFalse(both.isSse(), "sse 应被忽略（两种长连接语义互斥）");

        HttpGroovyScriptEngine.HttpTransaction decl = tx(group, "decl");
        assertTrue(decl.isSse(), "sse 与 response 同配 → sse 赢");
        assertNull(decl.getFixedResponse(), "response 节应被忽略（长连接无请求-响应语义）");
    }

    @Test
    @DisplayName("响应头：200 + text/event-stream + Transfer-Encoding: chunked；连接注册进组")
    void responseHeadIsChunkedEventStream() {
        sseA = newSseClient(rawA);
        assertEquals(1, group.sseSessions().clientCount(), "连接建立应注册进组");
        assertTrue(rawA.toString().contains("text/event-stream"), "Content-Type 应为 event-stream");
        assertTrue(rawA.toString().toLowerCase().contains("chunked"),
            "应显式声明 chunked: " + rawA);
    }

    @Test
    @DisplayName("同组扇出：脚本 broadcast → 全部 SSE 连接收到 data: 帧（chunked 分帧正确）")
    void fanoutToGroupClients() throws Exception {
        sseA = newSseClient(rawA);
        sseB = newSseClient(rawB);
        assertEquals(2, group.sseSessions().clientCount());

        Transaction quotes = group.transactions.get("quotes");
        quotes.execute(req(), new AbstractResponseContext() { });

        List<String> a = events(sseA, rawA);
        List<String> b = events(sseB, rawB);
        assertTrue(a.stream().anyMatch(e -> e.startsWith("FANOUT:")), "A 应收到 data: 帧: " + a + " ||| RAW=" + rawA);
        assertTrue(b.stream().anyMatch(e -> e.startsWith("FANOUT:")), "B 应收到 data: 帧（同组扇出）: " + b);
    }

    @Test
    @DisplayName("内部端点：POST /__sse/broadcast/{组}（body）→ SSE 连接收到，回 delivered:1")
    void internalEndpointBroadcast() {
        sseA = newSseClient(rawA);
        events(sseA, rawA);   // 消费已累积的（当前无事件）

        EmbeddedChannel http = newHttpChannel(engine, executor, metrics);
        DefaultFullHttpRequest post = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.POST, "/__sse/broadcast/sse");
        post.headers().set(HttpHeaderNames.HOST, "localhost");
        post.content().writeCharSequence("hello-from-job", StandardCharsets.UTF_8);
        http.writeInbound(encode(post));
        String resp = readHttpBody(http);
        assertTrue(resp.contains("\"delivered\":1"), "端点回执应为 delivered=1: " + resp);

        List<String> a = events(sseA, rawA);
        assertTrue(a.contains("hello-from-job"), "SSE 连接应收到 data: hello-from-job: " + a + " ||| RAW=" + rawA);
        http.finishAndReleaseAll();
    }

    @Test
    @DisplayName("无连接时广播返回 0（不报错）；组不存在 delivered=0 仍 200")
    void broadcastWithoutClientsReturnsZero() {
        assertEquals(0, group.sseSessions().broadcast("nobody"), "无连接广播应安全返回 0");

        EmbeddedChannel http = newHttpChannel(engine, executor, metrics);
        http.writeInbound(encode(new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.GET, "/__sse/broadcast/no-such-group")));
        String resp = readHttpBody(http);
        assertTrue(resp.contains("\"delivered\":0"), "组不存在应 delivered=0 且 200: " + resp);
        http.finishAndReleaseAll();
    }

    @Test
    @DisplayName("断连摘除：close 后 clientCount 归零；组重建清表（连接不关）")
    void lifecycleRemovesClients() throws Exception {
        sseA = newSseClient(rawA);
        assertEquals(1, group.sseSessions().clientCount());
        sseA.close();
        sseA.runPendingTasks();
        assertEquals(0, group.sseSessions().clientCount(), "断连后应摘除");

        sseB = newSseClient(rawB);
        assertEquals(1, group.sseSessions().clientCount());
        group.close();
        assertEquals(0, group.sseSessions().clientCount(), "组重建/卸载应清表（连接不关）");
    }
}
