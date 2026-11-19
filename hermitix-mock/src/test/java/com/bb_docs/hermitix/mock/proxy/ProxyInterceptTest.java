package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * **拦截式转发**：请求到达后先跑拦截脚本，脚本可——
 * <ul>
 *   <li>改写目标下游（按 header/参数分流到不同上游）</li>
 *   <li>短路（不转发、直接应答）</li>
 *   <li>改写请求本身（头/体）</li>
 * </ul>
 * 拦截失败不影响转发（回落静态 upstream）。
 */
class ProxyInterceptTest {

    @TempDir
    Path tempRoot;

    private final List<String> hitsA = new CopyOnWriteArrayList<>();
    private final List<String> hitsB = new CopyOnWriteArrayList<>();
    private final List<String> hitsC = new CopyOnWriteArrayList<>();
    private NioEventLoopGroup upGroup;
    private int portA, portB, portC;

    /** 起一个把收到的请求记到 sink、并按 path 前缀回不同体的上游。 */
    private void startUpstream(int port, List<String> sink, String tag) throws InterruptedException {
        upGroup = new NioEventLoopGroup(2);
        new ServerBootstrap().group(upGroup).channel(NioServerSocketChannel.class)
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast("codec", new HttpServerCodec());
                    ch.pipeline().addLast("agg", new HttpObjectAggregator(65536));
                    ch.pipeline().addLast("h", new SimpleChannelInboundHandler<FullHttpRequest>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
                            sink.add(req.headers().get("x-route-tag") + "|" + req.getUri());
                            byte[] body = ("FROM_" + tag).getBytes(StandardCharsets.UTF_8);
                            DefaultFullHttpResponse r = new DefaultFullHttpResponse(
                                HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(body));
                            r.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.length);
                            ctx.writeAndFlush(r);
                        }
                    });
                }
            }).bind(new InetSocketAddress("127.0.0.1", port)).sync();
    }

    private void writeInterceptTx(Path root, String group, String txName, String path,
                                  String interceptScript) throws IOException {
        Path txDir = root.resolve(group).resolve(txName);
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), """
            method: GET
            path: %s
            intercept: intercept
            main: main.groovy
            entry: execute
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: true
            """.formatted(path, portA));
        Files.writeString(txDir.resolve("main.groovy"), interceptScript);
    }

    private ProxyServerStarter startProxy(int port, Path root) throws Exception {
        System.setProperty("hermitix.proxyServer.scriptDir", root.toString());
        ProxyServerStarter starter = new ProxyServerStarter(port);
        starter.start();
        long end = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < end) {
            boolean listening;
            try (var s = new java.net.Socket("127.0.0.1", port)) {
                listening = true;
            } catch (IOException ignored) {
                listening = false;
            }
            // **必须等首扫完成**：端口先通、路由注册在另一线程（数百毫秒窗口）——
            // 只等端口会撞 404（本项目已知启动竞态，见 e2e 冒烟的 wait_log）。
            if (listening && ((ProxyGroovyScriptEngine) starter.scriptEngine()).isHotReloadStarted()) {
                return starter;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("代理端口/路由未就绪: " + port);
    }

    private String httpGet(int port, String path, String header, String value) throws Exception {
        var url = new java.net.URI("http://127.0.0.1:" + port + path);
        var conn = (java.net.HttpURLConnection) url.toURL().openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        if (header != null) {
            conn.setRequestProperty(header, value);
        }
        int code = conn.getResponseCode();
        var in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = in != null ? new String(in.readAllBytes(), StandardCharsets.UTF_8) : "";
        conn.disconnect();
        return code + " " + body;
    }

    @org.junit.jupiter.api.AfterEach
    void cleanup() {
        System.clearProperty("hermitix.proxyServer.scriptDir");
        if (upGroup != null) {
            upGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    // ===== 场景 1：脚本改写目标下游 =====

    @Test
    @DisplayName("拦截改写下游：按 header 分流到不同上游")
    void interceptRewritesTarget() throws Exception {
        portA = TestFixtures.freePort(); portB = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");
        startUpstream(portB, hitsB, "B");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeInterceptTx(root, "g", "route", "/api/route", """
            void intercept(request, response) {
                if (request.getHeader("x-target") == "B") {
                    request.setUpstream(com.bb_docs.hermitix.mock.server.engine.proxy
                        .ProxyGroovyScriptEngine.Upstream.of("127.0.0.1", %PORT_B%))
                }
            }
            void execute(request, response) { }
            """.replace("%PORT_B%", String.valueOf(portB)));
        ZipFixtures.zipGroup(root, "g", "route");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String r1 = httpGet(proxyPort, "/api/route", "x-target", "A");
            String r2 = httpGet(proxyPort, "/api/route", "x-target", "B");
            assertEquals("200 FROM_A", r1, "未指定 target → 回落静态 upstream A");
            assertEquals("200 FROM_B", r2, "指定 B → 应转发到上游 B");
            assertEquals(1, hitsA.size(), "A 应收到 1 次");
            assertEquals(1, hitsB.size(), "B 应收到 1 次");
        } finally {
            proxy.stop();
        }
    }

    // ===== 场景 2：短路 =====

    @Test
    @DisplayName("拦截短路：脚本自答，不转发")
    void interceptShortCircuits() throws Exception {
        portA = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeInterceptTx(root, "g", "sc", "/api/sc", """
            void intercept(request, response) {
                if (request.getHeader("x-block") != null) {
                    request.setUpstream(null)
                    response.setStatus(403)
                    response.setPayload("BLOCKED".getBytes("UTF-8"))
                }
            }
            void execute(request, response) { }
            """);
        ZipFixtures.zipGroup(root, "g", "sc");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String blocked = httpGet(proxyPort, "/api/sc", "x-block", "1");
            assertTrue(blocked.startsWith("403"), "短路应回 403，实际: " + blocked);
            assertTrue(blocked.endsWith("BLOCKED"), "短路应回脚本自答体，实际: " + blocked);
            String passed = httpGet(proxyPort, "/api/sc", null, null);
            assertEquals("200 FROM_A", passed, "未拦截应照常转发");
            assertEquals(1, hitsA.size(), "A 只应收到未拦截那 1 次");

            // **短路也要如实记录**：未转发时 upstream==null，记录必须回落「回给客户端的那份」
            // ——否则 jsonl 里 clientStatus=0、体为空，复盘时完全看不出请求其实被拒了。
            Path recDir = root.resolve("records").resolve("g");
            assertTrue(Files.isDirectory(recDir), "应生成记录目录: " + recDir);
            try (var fs = Files.list(recDir)) {
                Path recFile = fs.findFirst().orElseThrow(() -> new IllegalStateException("应有记录文件"));
                var lines = Files.readAllLines(recFile);
                assertTrue(lines.size() >= 2, "应有两条记录（短路 + 未拦截），实际: " + lines.size());

                String blockedLine = lines.stream()
                    .filter(l -> l.contains("\"uri\":\"/api/sc\"") && l.contains("\"upstreamStatus\":0"))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("应有一条未转发(upstreamStatus=0)的记录: " + lines));
                var node = com.bb_docs.hermitix.mock.server.base.Json.MAPPER.readTree(blockedLine);
                assertEquals(403, node.get("clientStatus").asInt(),
                    "短路记录应记客户端真正拿到的 403（不是 0）");
                String b64 = node.get("respBodyB64").asText();
                assertEquals("BLOCKED", new String(java.util.Base64.getDecoder().decode(b64), StandardCharsets.UTF_8),
                    "短路记录应含脚本自答体 BLOCKED");
                assertEquals("sc", node.get("tx").asText());
            }
        } finally {
            proxy.stop();
        }
    }

    // ===== 场景 3：拦截失败不拖累转发 =====

    @Test
    @DisplayName("拦截脚本抛错：回落静态 upstream，不 500")
    void interceptFailureFallsBack() throws Exception {
        portA = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeInterceptTx(root, "g", "boom", "/api/boom", """
            void intercept(request, response) {
                throw new RuntimeException("intercept boom")
            }
            void execute(request, response) { }
            """);
        ZipFixtures.zipGroup(root, "g", "boom");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/boom", null, null);
            assertEquals("200 FROM_A", resp, "拦截脚本抛错 → 应回落静态 upstream，不 500");
            assertEquals(1, hitsA.size(), "A 应收到 1 次");
        } finally {
            proxy.stop();
        }
    }

    // ===== 场景 4：拦截改写请求头 =====

    @Test
    @DisplayName("拦截改写请求：脚本设的头应到达上游")
    void interceptRewritesRequestHeaders() throws Exception {
        portA = TestFixtures.freePort(); portC = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");
        startUpstream(portC, hitsC, "C");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeInterceptTx(root, "g", "hdr", "/api/hdr", """
            void intercept(request, response) {
                request.setHeader("x-route-tag", "from-script")
            }
            void execute(request, response) { }
            """);
        ZipFixtures.zipGroup(root, "g", "hdr");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/hdr", null, null);
            assertEquals("200 FROM_A", resp);
            assertEquals(1, hitsA.size());
            assertTrue(hitsA.get(0).startsWith("from-script|"),
                "脚本设的 x-route-tag 应到达上游，实际: " + hitsA);
        } finally {
            proxy.stop();
        }
    }

    // ===== 场景 5：短路自答时响应头传 null（删头语义）不能把记录搞崩 =====

    @Test
    @DisplayName("短路 + 响应头置 null：记录应跳过该头而非 NPE")
    void shortCircuitWithNullHeaderValue() throws Exception {
        portA = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        // setHeader(name, null) 是「删该头」语义（基类允许 value 为 null）。
        // 短路时记录会走 singleToMulti 把单值表转多值表——若不过滤 null，
        // List.of(null) 会让记录路径 NPE（而记录失败只 WARN，响应仍能回，问题被藏住）。
        writeInterceptTx(root, "g", "nullhdr", "/api/nullhdr", """
            void intercept(request, response) {
                request.setUpstream(null)
                response.setStatus(204)
                response.setPayload(new byte[0])
                response.setHeader("x-drop-me", null)
                response.setHeader("x-keep-1", "kept1")
                response.setHeader("x-keep-2", "kept2")
            }
            void execute(request, response) { }
            """);        ZipFixtures.zipGroup(root, "g", "nullhdr");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/nullhdr", null, null);
            assertTrue(resp.startsWith("204"), "短路应回 204，实际: " + resp);
            assertTrue(hitsA.isEmpty(), "短路不应转发到上游");

            Path recDir = root.resolve("records").resolve("g");
            assertTrue(Files.isDirectory(recDir), "应生成记录目录");
            try (var fs = Files.list(recDir)) {
                Path recFile = fs.findFirst().orElseThrow(() -> new IllegalStateException("应有记录文件"));
                // 记录必须能写出来（没被 null 头搞崩），且 respHeaders 里没有那个被删的头
                var lines = Files.readAllLines(recFile);
                assertFalse(lines.isEmpty(), "应有一条记录");
                var node = com.bb_docs.hermitix.mock.server.base.Json.MAPPER.readTree(lines.get(0));
                assertEquals(204, node.get("clientStatus").asInt(), "短路记录应记 204");
                assertNull(node.get("respHeaders").get("x-drop-me"),
                    "置 null 的头不该出现在记录里");
                // **必须两个都在**：只断言一个的话，"只保留首条"这类退化照样绿
                // （LinkedHashMap 迭代顺序里它恰好排前面）——断言要能区分"部分对"与"全对"。
                assertEquals("kept1", node.at("/respHeaders/x-keep-1/0").asText(),
                    "正常设的头应出现在记录里: " + lines.get(0));
                assertEquals("kept2", node.at("/respHeaders/x-keep-2/0").asText(),
                    "第二个正常头也不能丢: " + lines.get(0));
            }
        } finally {
            proxy.stop();
        }
    }

    // ===== 场景 6：出站头删除语义（文档承诺但此前无测试） =====

    @Test
    @DisplayName("拦截删出站头：客户端发了该头，脚本置 null 后上游不应收到")
    void interceptDeletesOutboundHeader() throws Exception {
        portA = TestFixtures.freePort();
        startUpstream(portA, hitsA, "A");

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeInterceptTx(root, "g", "del", "/api/del", """
            void intercept(request, response) {
                request.setHeader("x-route-tag", null)
            }
            void execute(request, response) { }
            """);
        ZipFixtures.zipGroup(root, "g", "del");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/del", "x-route-tag", "client-sent");
            assertEquals("200 FROM_A", resp);
            assertEquals(1, hitsA.size());
            // sink 形如 "<x-route-tag 值>|<uri>"：客户端发了 client-sent，
            // 被删则上游收到 null → 拼成 "null|/api/del"。
            assertEquals("null|/api/del", hitsA.get(0),
                "置 null 应删掉该出站头，上游不该收到 client-sent: " + hitsA);
        } finally {
            proxy.stop();
        }
    }
}