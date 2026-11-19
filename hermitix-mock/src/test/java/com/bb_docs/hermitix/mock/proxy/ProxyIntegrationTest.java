package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import org.junit.jupiter.api.AfterEach;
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
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 代理挡板集成测试：**真起本地上游 + 真起代理端口**，验证转发、记录、断连降级三条主链路。
 *
 * <p>这是本模式唯一能证明"转发真的通"的测试层——pipeline 单测走不了上游，
 * 引擎单测碰不到网络。
 */
class ProxyIntegrationTest {

    @TempDir
    Path tempRoot;

    /** 收到的上游请求快照（用于断言挡板确实把客户端请求转上去了）。 */
    private final List<String> upstreamHits = new CopyOnWriteArrayList<>();
    private EventLoopGroup upstreamGroup;
    private int upstreamPort;

    @AfterEach
    void cleanup() {
        System.clearProperty("hermitix.proxyServer.scriptDir");
        if (upstreamGroup != null) {
            upstreamGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** 起一个本地 HTTP 上游：回固定响应，并记录收到的 method+uri+body。 */
    private void startUpstream() throws InterruptedException {
        try (ServerSocket s = new ServerSocket(0)) {
            upstreamPort = s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        upstreamGroup = new NioEventLoopGroup(2);
        new ServerBootstrap().group(upstreamGroup)
            .channel(NioServerSocketChannel.class)
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast("codec", new HttpServerCodec());
                    ch.pipeline().addLast("agg", new HttpObjectAggregator(65536));
                    ch.pipeline().addLast("echo", new SimpleChannelInboundHandler<FullHttpRequest>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
                            upstreamHits.add(req.method().name() + " " + req.uri()
                                + " body=" + req.content().toString(StandardCharsets.UTF_8)
                                + " tag=" + req.headers().get("x-req-tag")
                                + " conn=" + req.headers().get("connection")
                                + " pauth=" + req.headers().get("proxy-authorization"));
                            byte[] body = "UPSTREAM_OK".getBytes(StandardCharsets.UTF_8);
                            DefaultFullHttpResponse resp = new DefaultFullHttpResponse(
                                HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(body));
                            resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.length);
                            resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/x-upstream");
                            resp.headers().set("x-upstream-marker", "mark-42");
                            resp.headers().set("X-Canon", "canon-1");   // 规范性大小写：验证记录把头名归一为小写
                            resp.headers().set(HttpHeaderNames.SET_COOKIE, "session=abc");
                            ctx.writeAndFlush(resp);
                        }
                    });
                }
            })
            .bind(new InetSocketAddress("127.0.0.1", upstreamPort)).sync();
    }

    /**
     * 起代理并等**端口可连 + 首次扫描已完成**。
     *
     * <p>只等端口不够：端口先通、首扫登记路由在另一线程（数百毫秒窗口），
     * 立刻发请求会撞 404——这是 e2e 启动竞态的同款坑（CHANGELOG 0.0.2 记过）。
     * 这里直接查引擎的交易表是否非空，比刮日志可靠。
     */
    private ProxyServerStarter startProxy(int port, Path scriptDir) throws Exception {
        System.setProperty("hermitix.proxyServer.scriptDir", scriptDir.toString());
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
            if (listening && routesRegistered(starter)) {
                return starter;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("代理端口/路由未就绪: " + port);
    }

    /** 引擎是否已完成首次扫描（首扫跑完才会置位；比刮日志可靠）。 */
    private boolean routesRegistered(ProxyServerStarter starter) {
        return ((ProxyGroovyScriptEngine) starter.scriptEngine()).isHotReloadStarted();
    }

    private String httpGet(int port, String path) throws Exception {
        var url = new java.net.URI("http://127.0.0.1:" + port + path);
        var conn = (java.net.HttpURLConnection) url.toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        int code = conn.getResponseCode();
        var in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = in != null ? new String(in.readAllBytes(), StandardCharsets.UTF_8) : "";
        conn.disconnect();
        return code + " " + body;
    }

    @Test
    @DisplayName("转发打通：客户端请求到达代理后被转到真实上游，上游响应原样回客户端")
    void forwardsToUpstream() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "ping", """
            method: GET
            path: /api/ping
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: true
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "ping");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/ping");
            assertTrue(resp.startsWith("200 "), "应回上游的 200，实际: " + resp);
            assertTrue(resp.contains("UPSTREAM_OK"), "响应体应来自上游，实际: " + resp);
            // 等待上游侧记录（异步）
            long end = System.currentTimeMillis() + 5000;
            while (upstreamHits.isEmpty() && System.currentTimeMillis() < end) {
                Thread.sleep(100);
            }
            assertEquals(List.of("GET /api/ping body= tag=null conn=null pauth=null"), upstreamHits,
                "上游应收到且只收到一次经代理转发的请求");

            // 记录文件应生成且含上游状态
            Path recDir = root.resolve("records").resolve("g");
            assertTrue(Files.isDirectory(recDir), "应生成记录目录: " + recDir);
            Path recFile;
            try (var fs = Files.list(recDir)) {
                recFile = fs.findFirst().orElseThrow(() -> new IllegalStateException("应有记录文件"));
            }
            String line = Files.readString(recFile).trim();
            var node = com.bb_docs.hermitix.mock.server.base.Json.MAPPER.readTree(line);
            assertEquals("g", node.get("group").asText());
            assertEquals(200, node.get("upstreamStatus").asInt());
            assertEquals("GET", node.get("method").asText());
            assertTrue(node.get("ok").asBoolean());
            String expectedB64 = java.util.Base64.getEncoder()
                .encodeToString("UPSTREAM_OK".getBytes(StandardCharsets.UTF_8));
            assertEquals(expectedB64, node.get("respBodyB64").asText(),
                "记录里应含上游响应体（Base64，由实际期望值算出而非硬编码）");
            // 记录头名归一为小写（跨端一致：Go/Rust 本就小写）——上游发的是 "X-Canon"
            assertNotNull(node.get("respHeaders").get("x-canon"),
                "记录应把头名归一为小写，实得 " + node.get("respHeaders"));
            assertNull(node.get("respHeaders").get("X-Canon"), "不应保留规范性大小写");
        } finally {
            proxy.stop();
        }
    }

    @Test
    @DisplayName("上游不可达：回 502 且不挂住连接（降级而非静默）")
    void upstreamDownReturns502() throws Exception {
        // 占一个端口再松开，确保没人监听
        int deadPort = TestFixtures.freePort();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "down", """
            method: GET
            path: /api/down
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
              connectTimeoutMs: 1000
              readTimeoutMs: 1000
            main: main.groovy
            entry: execute
            """.formatted(deadPort));
        ZipFixtures.zipGroup(root, "g", "down");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/down");
            assertTrue(resp.startsWith("502"), "上游不可达应回 502，实际: " + resp);
        } finally {
            proxy.stop();
        }
    }

    @Test
    @DisplayName("纯观测（无上游）：200 observe-only，不尝试连接")
    void observeOnlyNoUpstream() throws Exception {
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "obs", """
            method: GET
            path: /api/obs
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "obs");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/obs");
            assertTrue(resp.startsWith("200 "), "纯观测应回 200，实际: " + resp);
        } finally {
            proxy.stop();
        }
    }

    @Test
    @DisplayName("全局响应延时（pacing）：代理回写给客户端被延 ~N ms")
    void globalResponseDelayAppliesToProxy() throws Exception {
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "ping", """
            method: GET
            path: /api/ping
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "ping");

        System.setProperty("hermitix.proxyServer.responseDelayMs", "300");
        try {
            ProxyServerStarter proxy = startProxy(proxyPort, root);
            try {
                long t0 = System.currentTimeMillis();
                String resp = httpGet(proxyPort, "/api/ping");
                long elapsed = System.currentTimeMillis() - t0;
                assertTrue(resp.startsWith("200 "), "应回上游的 200，实际: " + resp);
                assertTrue(elapsed >= 280, "代理回写应延 ~300ms，实得 " + elapsed + "ms");
            } finally {
                proxy.stop();
            }
        } finally {
            System.clearProperty("hermitix.proxyServer.responseDelayMs");
        }
    }

    @Test
    @DisplayName("未命中：404，不连上游")
    void noRoute404() throws Exception {
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/not-exist");
            assertTrue(resp.startsWith("404"), "未命中应回 404，实际: " + resp);
        } finally {
            proxy.stop();
        }
    }

    /**
     * **核心卖点验证**：脚本能读到上游响应，并改写要发回客户端的内容。
     *
     * <p>此前所有测试的脚本都是空的 `void execute(a,b){}`，这条承诺从未被验证——
     * 若 `ProxyResponseContext` 的上游字段没填、或脚本的 setPayload 没进 writeBack，
     * 空脚本测试全都发现不了。
     */
    @Test
    @DisplayName("脚本观测：读上游响应并改写客户端响应（含自定义头）")
    void scriptObservesAndRewrites() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeTxWithScript(root, "g", "obs", """
            method: GET
            path: /api/obs
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort),
            """
            void execute(request, response) {
                def up = response.getUpstreamBodyText()
                def st = response.getUpstreamStatus()
                response.setPayload(("SCRIPTED[" + st + "]:" + up).getBytes("UTF-8"))
                response.setHeader("x-scripted", "yes")
            }
            """);
        ZipFixtures.zipGroup(root, "g", "obs");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            var url = new java.net.URI("http://127.0.0.1:" + proxyPort + "/api/obs");
            var conn = (java.net.HttpURLConnection) url.toURL().openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            int code = conn.getResponseCode();
            String body = new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String hdr = conn.getHeaderField("x-scripted");
            conn.disconnect();

            assertEquals(200, code, "上游 200 应透传");
            assertEquals("SCRIPTED[200]:UPSTREAM_OK", body,
                "客户端响应应是脚本**改写后**的内容——证明脚本读到了上游响应");
            assertEquals("yes", hdr, "脚本设的自定义响应头应写回客户端");
        } finally {
            proxy.stop();
        }
    }

    /**
     * **上游响应头必须透传给客户端**。
     *
     * <p>代理若丢上游的 Content-Type / Set-Cookie / Location，客户端拿到的就是"有体无型"的
     * 响应——真实场景直接不可用。这条此前无任何测试覆盖。
     */
    @Test
    @DisplayName("上游响应头透传：Content-Type / Set-Cookie / 自定义头都到达客户端")
    void upstreamHeadersForwarded() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "hdr", """
            method: GET
            path: /api/hdr
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "hdr");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            var url = new java.net.URI("http://127.0.0.1:" + proxyPort + "/api/hdr");
            var conn = (java.net.HttpURLConnection) url.toURL().openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            int code = conn.getResponseCode();
            String ct = conn.getHeaderField("Content-Type");
            String marker = conn.getHeaderField("x-upstream-marker");
            String cookie = conn.getHeaderField("Set-Cookie");
            conn.disconnect();

            assertEquals(200, code);
            assertEquals("application/x-upstream", ct,
                "上游 Content-Type 应透传（否则客户端拿到有体无型的响应）");
            assertEquals("mark-42", marker, "上游自定义头应透传");
            assertTrue(cookie != null && cookie.contains("session=abc"),
                "上游 Set-Cookie 应透传，实际: " + cookie);
        } finally {
            proxy.stop();
        }
    }

    /**
     * **请求方向转发**：POST 的请求体、自定义头、query 都必须到达上游。
     *
     * <p>此前只测过无体的 GET——代理若丢请求体，所有 POST 类交易全废，而测试全绿。
     */
    @Test
    @DisplayName("请求转发：POST 体 + 自定义头 + query 都到达上游")
    void forwardsRequestBodyHeadersQuery() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "post", """
            method: POST
            path: /api/post
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "post");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            var url = new java.net.URI("http://127.0.0.1:" + proxyPort + "/api/post?q=1");
            var conn = (java.net.HttpURLConnection) url.toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("x-req-tag", "T1");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.getOutputStream().write("payload-123".getBytes(StandardCharsets.UTF_8));
            int code = conn.getResponseCode();
            conn.disconnect();
            assertEquals(200, code);

            long end = System.currentTimeMillis() + 5000;
            while (upstreamHits.isEmpty() && System.currentTimeMillis() < end) {
                Thread.sleep(100);
            }
            assertEquals(List.of("POST /api/post?q=1 body=payload-123 tag=T1 conn=null pauth=null"), upstreamHits,
                "上游应收到 POST 体、query 与自定义头");
        } finally {
            proxy.stop();
        }
    }

    /**
     * **上游"黑洞"**（TCP 连得上、但永不回响应）：代理必须在 readTimeoutMs 内回 502，
     * 不能无限挂着——否则一个卡住的上游会拖死代理的业务线程与客户端连接。
     */
    @Test
    @DisplayName("上游黑洞：读超时后回 502，不无限挂起")
    void upstreamBlackHoleTimesOut() throws Exception {
        // 裸 ServerSocket：accept 后什么都不做（不回响应）
        int blackHole;
        try (ServerSocket ss = new ServerSocket(0)) {
            blackHole = ss.getLocalPort();
        }
        var server = new ServerSocket(blackHole);
        Thread acceptor = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    var conn = server.accept();   // 收下连接，永不写响应
                    conn.setSoTimeout(60000);
                }
            } catch (IOException ignored) {
                // 测试结束关闭 socket 时正常抛出
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "blackhole", """
            method: GET
            path: /api/blackhole
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
              connectTimeoutMs: 1000
              readTimeoutMs: 1500
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(blackHole));
        ZipFixtures.zipGroup(root, "g", "blackhole");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            long t0 = System.currentTimeMillis();
            String resp = httpGet(proxyPort, "/api/blackhole");
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(resp.startsWith("502"),
                "上游不回响应应回 502，实际: " + resp);
            assertTrue(elapsed < 8000,
                "应在读超时（1.5s）附近返回而非无限挂起，实际耗时 " + elapsed + "ms");
        } finally {
            proxy.stop();
            acceptor.interrupt();
            server.close();
        }
    }

    /**
     * `record.enabled: false` 必须**真的不写记录**。
     *
     * <p>多处测试都配了这个开关，但从未断言"确实没落盘"——开关若被忽略，
     * 测试仍全绿（只是悄悄写了文件）。
     */
    @Test
    @DisplayName("record.enabled=false：不生成记录文件")
    void recordDisabledWritesNothing() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "norec", """
            method: GET
            path: /api/norec
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "norec");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            assertTrue(httpGet(proxyPort, "/api/norec").startsWith("200 "));
            Thread.sleep(500);   // 给记录（若有）落盘的机会
            Path recDir = root.resolve("records").resolve("g");
            assertFalse(Files.isDirectory(recDir),
                "record.enabled=false 时不该建记录目录/" + recDir);
        } finally {
            proxy.stop();
        }
    }

    /**
     * 交易级 `record.dir` 覆盖：记录必须落到指定目录，**而不是**默认的
     * `<脚本目录>/records/<组名>`。
     *
     * <p>这个配置只在 application-proxyServer.yaml 的注释里提过一句、设计文档没写、
     * 也从未被测——属于"功能存在但没人知道、坏了没人发现"那一类。
     */
    @Test
    @DisplayName("record.dir 覆盖：记录落到指定目录而非默认目录")
    void recordDirOverride() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Path customDir = tempRoot.resolve("custom-records").resolve("g");
        Files.createDirectories(root);
        // **必须用绝对路径**：`resolveDir` 对交易级 record.dir 是裸 `Path.of(...)`
        // （不像默认路径那样拼 scriptRootDir），相对路径会落到**进程工作目录**——
        // 那会把记录写进仓库，测试反而污染源码树。这一条也是本测试在守的不变式。
        TxFixtures.writeTx(root, "g", "withdir", """
            method: GET
            path: /api/withdir
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: true
              dir: %s
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort, customDir.toString().replace('\\', '/')));
        ZipFixtures.zipGroup(root, "g", "withdir");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            assertTrue(httpGet(proxyPort, "/api/withdir").startsWith("200 "));

            Path defaultDir = root.resolve("records").resolve("g");
            boolean sawOverride = false;
            long end = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < end && !sawOverride) {
                sawOverride = Files.isDirectory(customDir)
                    && !Files.list(customDir).toList().isEmpty();
                if (!sawOverride) {
                    Thread.sleep(100);
                }
            }
            assertTrue(sawOverride, "record.dir 指定的目录应出现记录文件: " + customDir);
            assertFalse(Files.isDirectory(defaultDir) && !Files.list(defaultDir).toList().isEmpty(),
                "配了 record.dir 就不该再往默认目录写: " + defaultDir);
        } finally {
            proxy.stop();
        }
    }

    /**
     * **并发**：多请求同时打代理，全部应正确应答、互不串扰。
     *
     * <p>代理的 `recorders`(ConcurrentHashMap) 与 `Metrics` 是共享状态，转发在业务池多线程跑——
     * 单条串行测试覆盖不到这个维度。
     */
    @Test
    @DisplayName("并发：50 个并行请求全部正确应答，无串扰/异常")
    void concurrentRequests() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "conc", """
            method: GET
            path: /api/conc
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: true
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "conc");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            int n = 50;
            var pool = java.util.concurrent.Executors.newFixedThreadPool(16);
            var results = new java.util.concurrent.atomic.AtomicInteger();
            var failures = new java.util.concurrent.ConcurrentLinkedQueue<String>();
            var latch = new java.util.concurrent.CountDownLatch(n);
            for (int i = 0; i < n; i++) {
                pool.submit(() -> {
                    try {
                        String r = httpGet(proxyPort, "/api/conc");
                        if (r.startsWith("200 ") && r.endsWith("UPSTREAM_OK")) {
                            results.incrementAndGet();
                        } else {
                            failures.add(r);
                        }
                    } catch (Exception e) {
                        failures.add(e.toString());
                    } finally {
                        latch.countDown();
                    }
                });
            }
            assertTrue(latch.await(30, java.util.concurrent.TimeUnit.SECONDS), "并发请求应在 30s 内全部完成");
            pool.shutdownNow();
            assertEquals(n, results.get(),
                "全部 " + n + " 个并发请求都应拿到正确响应；失败样本: " + failures);
        } finally {
            proxy.stop();
        }
    }

    /**
     * **明示承诺验证**：观测脚本（{@code entry}）抛异常时，上游响应仍按原样回给客户端
     * （观测失败 ≠ 转发失败）。
     *
     * <p><b>观测脚本</b>只做观测，转发由配置 + Java 侧保证——脚本再错也不能让已拿到的上游响应丢掉。
     * 注意与<b>拦截脚本</b>（{@code intercept}，转发前）区分：那个抛错是回落静态 upstream，见
     * {@code ProxyInterceptTest.interceptFailureFallsBack}。
     */
    @Test
    @DisplayName("脚本抛异常：上游响应仍原样回客户端（观测失败不拖累转发）")
    void scriptFailureStillReturnsUpstream() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        writeTxWithScript(root, "g", "boom", """
            method: GET
            path: /api/boom
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort),
            """
            void execute(request, response) {
                throw new RuntimeException("脚本故意抛错")
            }
            """);
        ZipFixtures.zipGroup(root, "g", "boom");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String resp = httpGet(proxyPort, "/api/boom");
            assertTrue(resp.startsWith("200 "), "脚本抛错不该改变状态码，实际: " + resp);
            assertTrue(resp.endsWith("UPSTREAM_OK"),
                "脚本抛错时上游响应体仍应原样回发，实际: " + resp);
        } finally {
            proxy.stop();
        }
    }

    /**
     * **热加载**：改交易的上游后，无需重启即生效（平台核心能力，对代理未测过）。
     *
     * <p>起点指向上游的**死端口**（回 502），重写 zip 指向**活端口**后，
     * 下一轮扫描应生效 → 客户端从 502 变 200。
     */
    @Test
    @DisplayName("热加载：改 upstream 后无需重启即生效")
    void hotReloadUpstream() throws Exception {
        startUpstream();
        int deadPort = TestFixtures.freePort();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);

        String yamlTemplate = """
            method: GET
            path: /api/hot
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
              connectTimeoutMs: 1000
              readTimeoutMs: 1000
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """;
        TxFixtures.writeTx(root, "g", "hot", yamlTemplate.formatted(deadPort));
        ZipFixtures.zipGroup(root, "g", "hot");

        // 起代理时把扫描间隔压到 1s（默认 5s，测试等不起）
        System.setProperty("hermitix.proxyServer.scanIntervalSeconds", "1");
        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String before = httpGet(proxyPort, "/api/hot");
            assertTrue(before.startsWith("502"), "死端口应回 502，实际: " + before);

            // 重写交易指向活端口（mtime + 内容都变 → 引擎会重载）
            TxFixtures.writeTx(root, "g", "hot", yamlTemplate.formatted(upstreamPort));
            ZipFixtures.zipGroup(root, "g", "hot");

            // 等热加载（最多 15s）
            String after = before;
            long end = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < end) {
                after = httpGet(proxyPort, "/api/hot");
                if (after.startsWith("200 ")) {
                    break;
                }
                Thread.sleep(500);
            }
            assertTrue(after.startsWith("200 "),
                "改 upstream 后热加载应生效（502→200），实际: " + after);
            assertTrue(after.endsWith("UPSTREAM_OK"), "应是活上游的响应体，实际: " + after);
        } finally {
            proxy.stop();
            System.clearProperty("hermitix.proxyServer.scanIntervalSeconds");
        }
    }

    /**
     * **上游返回畸形响应**（HTTP 解不了）：走 `exceptionCaught` 路径，应回 502 且不挂起。
     *
     * <p>该路径此前无测试；且它一度漏了 `ctx.close()`（FD 会悬着），本测试保证这条路径被走到。
     */
    @Test
    @DisplayName("上游畸形响应：回 502，不挂起")
    void upstreamGarbageReturns502() throws Exception {
        // **探测与使用同一 socket**（消除「探测关闭后重绑」的端口竞态窗口——
        // 竞态期被其它测试的服务抢绑时，代理会把请求转给那个服务、回非 502 状态）
        var server = new ServerSocket(0);
        int garbagePort = server.getLocalPort();
        Thread t = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    var conn = server.accept();
                    conn.getOutputStream().write("THIS IS NOT HTTP\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    conn.getOutputStream().flush();
                    conn.close();
                }
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "garbage", """
            method: GET
            path: /api/garbage
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
              connectTimeoutMs: 1000
              readTimeoutMs: 2000
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(garbagePort));
        ZipFixtures.zipGroup(root, "g", "garbage");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            long t0 = System.currentTimeMillis();
            // **raw socket 直读状态行**：HttpURLConnection 在全量并跑下对失败响应会返回
            // JDK 内部码 999（连接层噪声），掩盖代理真实回包——本测试的目标是「代理回了 502」，
            // 故绕开 JDK 客户端层直读原始字节（间歇失败排查 2026-11-12）。
            String statusLine = rawStatusLine(proxyPort, "/api/garbage");
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(statusLine.contains(" 502 "), "畸形上游响应应回 502，实际状态行: " + statusLine);
            assertTrue(elapsed < 8000, "不应挂起，实际耗时 " + elapsed + "ms");
        } finally {
            proxy.stop();
            t.interrupt();
            server.close();
        }
    }

    /** 原始 socket 发 GET 并返回**状态行**（不经 JDK HttpURLConnection）。 */
    private String rawStatusLine(int port, String path) throws Exception {
        try (var socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(8000);
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\n"
                + "Host: localhost\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                socket.getInputStream(), StandardCharsets.US_ASCII));
            String statusLine = reader.readLine();
            return statusLine != null ? statusLine : "<无响应>";
        }
    }

    /**
     * **上游连上就断**（写出站请求失败）：应回 502、不挂起。
     *
     * <p>这条路径此前也漏了关 Channel：readTimedOut / channelRead0 / exceptionCaught
     * 三条终止路径都关了，唯独 `writeAndFlush` 的失败监听只 `fail(promise)` 不关
     * ——出站 Channel 悬着，而**出站复用共享 worker 组**，FD 会持续累积、拖垮整个进程。
     *
     * <p>**诚实说明（别把本条当成 close 的回归守卫）**：断言的是「路径可复现 + 回 502 +
     * 不挂起」，**不断言 Channel 被关**——测试拿不到出站 Channel 的句柄。实测确认：
     * 把 `w.channel().close()` 删掉，本条依然全绿（与 {@code upstreamGarbageReturns502}
     * 同样的限制）。本条的真正价值是**让这条路径不会再被遗忘**（此前完全没有测试走到它），
     * close 本身靠代码评审与这里的注释保。
     */
    @Test
    @DisplayName("上游连上即断（写出站请求失败）：回 502，不挂起")
    void upstreamClosesBeforeReadReturns502() throws Exception {
        int dropPort;
        try (ServerSocket s = new ServerSocket(0)) {
            dropPort = s.getLocalPort();
        }
        var server = new ServerSocket(dropPort);
        Thread t = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    var conn = server.accept();
                    conn.close();   // 连上就关：客户端 writeAndFlush 会失败
                }
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();

        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "drop", """
            method: GET
            path: /api/drop
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
              connectTimeoutMs: 1000
              readTimeoutMs: 3000
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(dropPort));
        ZipFixtures.zipGroup(root, "g", "drop");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            long t0 = System.currentTimeMillis();
            String resp = httpGet(proxyPort, "/api/drop");
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(resp.startsWith("502"),
                "写出站请求失败应回 502，实际: " + resp);
            assertTrue(elapsed < 8000, "不应挂起，实际耗时 " + elapsed + "ms");
        } finally {
            proxy.stop();
            t.interrupt();
            server.close();
        }
    }

    /**
     * **hop-by-hop 头不透传**（RFC 7230 §6.1）：`Connection` / `Proxy-Authorization` 等
     * 逐跳头必须被代理消费，不能转给上游——尤其 `Proxy-Authorization` 转发出去会把
     * **本代理的凭证泄漏给上游**（安全）。
     */
    @Test
    @DisplayName("hop-by-hop 头不透传：Connection / Proxy-Authorization 不到上游")
    void hopByHopHeadersStripped() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "hop", """
            method: GET
            path: /api/hop
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upstreamPort));
        ZipFixtures.zipGroup(root, "g", "hop");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            // 裸 socket：HttpURLConnection 不让设这两个头
            try (var sock = new java.net.Socket("127.0.0.1", proxyPort)) {
                var os = sock.getOutputStream();
                os.write(("GET /api/hop HTTP/1.1\r\n"
                    + "Host: 127.0.0.1\r\n"
                    + "Connection: keep-alive\r\n"
                    + "Proxy-Authorization: Basic c2VjcmV0\r\n"
                    + "x-req-tag: HOP\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                os.flush();
                sock.getInputStream().readAllBytes();
            }
            long end = System.currentTimeMillis() + 5000;
            while (upstreamHits.isEmpty() && System.currentTimeMillis() < end) {
                Thread.sleep(100);
            }
            assertEquals(1, upstreamHits.size(), "上游应收到一次请求");
            String hit = upstreamHits.get(0);
            assertTrue(hit.contains("conn=null"), "Connection 不应被转发，实际: " + hit);
            assertTrue(hit.contains("pauth=null"), "Proxy-Authorization 不应被转发（凭证泄漏），实际: " + hit);
            assertTrue(hit.contains("tag=HOP"), "普通头仍应转发，实际: " + hit);
        } finally {
            proxy.stop();
        }
    }

    /** 同 writeTx，但可指定脚本正文（验脚本观测用）。 */
    private void writeTxWithScript(Path root, String group, String txName,
                                   String yaml, String script) throws IOException {
        Path txDir = root.resolve(group).resolve(txName);
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), yaml);
        Files.writeString(txDir.resolve("main.groovy"), script);
    }
}