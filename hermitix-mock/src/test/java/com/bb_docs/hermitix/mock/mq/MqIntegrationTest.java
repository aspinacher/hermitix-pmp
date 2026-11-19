package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MQ（STOMP）真实端口集成测试：
 * 复制样例组 zip，启动 MqServerBootstrap，原生 socket 验证
 * CONNECT 握手 / SEND+reply-to 请求应答 / SEND 无 reply-to 发布订阅 / 未匹配 ERROR。
 */
class MqIntegrationTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private MqGroovyScriptEngine engine;
    private MqServerBootstrap server;
    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;

    private static final int PORT = 28613;

    @BeforeEach
    void setUp() throws IOException {
        scriptRootDir = tempRoot.resolve("scripts").resolve("mqServer");
        Files.createDirectories(scriptRootDir);
        Path projectScripts = Path.of("scripts/mqServer").toAbsolutePath();
        Files.copy(projectScripts.resolve("notify.zip"), scriptRootDir.resolve("notify.zip"));
        Files.copy(projectScripts.resolve("rpc.zip"), scriptRootDir.resolve("rpc.zip"));
        Files.copy(projectScripts.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));

        engine = new MqGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        bossGroup = new NioEventLoopGroup(1, new DefaultThreadFactory("test-mq-boss"));
        workerGroup = new NioEventLoopGroup(2, new DefaultThreadFactory("test-mq-worker"));
        server = new MqServerBootstrap(PORT, engine, bossGroup, workerGroup, new com.bb_docs.hermitix.mock.server.base.ScriptExecutor(), new com.bb_docs.hermitix.mock.server.base.Metrics("mqServer", "test", "0"));
        Thread t = new Thread(() -> {
            try {
                server.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "test-mq-server");
        t.setDaemon(true);
        t.start();

        long deadline = System.currentTimeMillis() + 5000;
        while (!server.isStarted() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertTrue(server.isStarted(), "MQ Server 应在 5 秒内启动");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.shutdown();
        }
        if (bossGroup != null) {
            // **确定性排空**：shutdownGracefully() 默认异步，已建立连接可能仍挂在组上未关，
            // 下一个 @BeforeEach 同端口 bind 会撞 Address already in use（JDK25/Windows 下
            // SO_REUSEADDR 不再兜底；quietPeriod=0 保证快速）。见 adr/D6。
            bossGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (engine != null) {
            engine.close();
        }
    }

    /** 读取直到 NULL 的一个帧文本。 */
    private static String readFrame(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != 0 && b != -1) {
            sb.append((char) b);
        }
        return sb.toString();
    }

    private static void send(OutputStream out, String command, String headers, String body) throws IOException {
        out.write((command + "\n" + headers + "\n" + body).getBytes(StandardCharsets.UTF_8));
        out.write(0);
        out.flush();
    }

    @Test
    @DisplayName("CONNECT 握手返回 CONNECTED")
    void connect_handshake() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", PORT)) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\nhost:test\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            String reply = readFrame(socket.getInputStream());
            assertTrue(reply.startsWith("CONNECTED"), "应回 CONNECTED: " + reply);
            assertTrue(reply.contains("version:1.2"), "应含版本: " + reply);
        }
    }

    @Test
    @DisplayName("请求-应答：SEND reply-to → MESSAGE 回发 correlation-id")
    void sendWithReplyTo_requestReply() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", PORT)) {
            socket.setSoTimeout(5000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in); // CONNECTED

            send(out, "SEND",
                "destination:/queue/account.query\nreply-to:/temp-queue/r1\ncorrelation-id:corr-9527\n",
                "{\"acct\":\"6222\"}");

            String reply = readFrame(in);
            assertTrue(reply.startsWith("MESSAGE"), "应回 MESSAGE: " + reply);
            assertTrue(reply.contains("destination:/temp-queue/r1"), "应回发 reply-to: " + reply);
            assertTrue(reply.contains("correlation-id:corr-9527"), "应透传 correlation-id: " + reply);
            assertTrue(reply.contains("6222000011112222"), "应含脚本应答体: " + reply);
        }
    }

    @Test
    @DisplayName("发布订阅：SEND 无 reply-to → 投递给订阅者")
    void pubSub_deliverToSubscriber() throws Exception {
        try (Socket subscriber = new Socket("127.0.0.1", PORT);
             Socket publisher = new Socket("127.0.0.1", PORT)) {
            subscriber.setSoTimeout(8000);
            publisher.setSoTimeout(5000);
            InputStream subIn = subscriber.getInputStream();
            OutputStream subOut = subscriber.getOutputStream();
            InputStream pubIn = publisher.getInputStream();
            OutputStream pubOut = publisher.getOutputStream();

            // 订阅者连接并订阅
            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/transfer.notify\nid:sub-1\n", "");

            // 发布者连接并发消息
            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/transfer.notify\n",
                "transfer-done-001");

            // 订阅者收到 MESSAGE
            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"), "订阅者应收到 MESSAGE: " + delivered);
            assertTrue(delivered.contains("destination:/queue/transfer.notify"),
                "目的地应一致: " + delivered);
            assertTrue(delivered.contains("transfer-done-001"), "体应含原消息: " + delivered);
        }
    }

    /** 建一个临时组：脚本设响应头 x-tag，用于验证发布订阅路径也带上脚本响应头。 */
    private void writeHeaderGroup() throws IOException {
        Path g = scriptRootDir.resolve("hdr").resolve("t");
        Files.createDirectories(g);
        Files.writeString(g.resolve("transaction.yaml"), """
            destination: /queue/hdr
            main: main.groovy
            entry: execute
            """);
        Files.writeString(g.resolve("main.groovy"), """
            import com.bb_docs.hermitix.mock.server.mq.context.MqRequestContext
            import com.bb_docs.hermitix.mock.server.mq.context.MqResponseContext
            void execute(MqRequestContext request, MqResponseContext response) {
                response.setHeader('x-tag', 'v1')
                response.setPayloadText('ok')
            }
            """);
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(scriptRootDir.resolve("hdr.zip")))) {
            try (var walk = Files.walk(scriptRootDir.resolve("hdr"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        scriptRootDir.resolve("hdr").relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
    }

    @Test
    @DisplayName("发布订阅：投递的 MESSAGE 带上脚本设的响应头")
    void pubSub_carriesResponseHeaders() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket subscriber = new Socket("127.0.0.1", PORT);
             Socket publisher = new Socket("127.0.0.1", PORT)) {
            subscriber.setSoTimeout(8000);
            publisher.setSoTimeout(5000);
            InputStream subIn = subscriber.getInputStream();
            OutputStream subOut = subscriber.getOutputStream();
            InputStream pubIn = publisher.getInputStream();
            OutputStream pubOut = publisher.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:s1\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");

            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"), "订阅者应收到 MESSAGE: " + delivered);
            assertTrue(delivered.contains("x-tag:v1"), "应带上脚本设的响应头: " + delivered);
        }
    }

    @Test
    @DisplayName("按订阅 id 退订：退订 sub-1 后 sub-2 仍收得到（不再误删整条连接）")
    void unsubscribeById_keepsOtherSubscription() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            // 同一连接对同一目的地订阅两次（不同 id，STOMP 合法）
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:sub-1\n", "");
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:sub-2\n", "");
            // 只退订 sub-1
            send(subOut, "UNSUBSCRIBE", "destination:/queue/hdr\nid:sub-1\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");

            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"),
                "退订 sub-1 后 sub-2 应仍收到投递: " + delivered);
        }
    }

    @Test
    @DisplayName("UNSUBSCRIBE 只带 id（无 destination）：按 id 退订，之后不再投递")
    void unsubscribeByIdOnly() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(1500);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:s1\n", "");
            send(subOut, "UNSUBSCRIBE", "id:s1\n", "");   // STOMP 1.2 允许只带 id

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");

            // 已退订 ⇒ 不应再收到 MESSAGE
            assertThrows(java.net.SocketTimeoutException.class, () -> readFrame(subIn),
                "仅带 id 的退订也应生效，不应再投递");
        }
    }

    @Test
    @DisplayName("两连接用同一订阅 id：互不覆盖，都收到投递")
    void sameSubscriptionIdAcrossConnections() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket s1 = new Socket("127.0.0.1", PORT);
             Socket s2 = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            s1.setSoTimeout(8000);
            s2.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream in1 = s1.getInputStream();
            InputStream in2 = s2.getInputStream();
            OutputStream out1 = s1.getOutputStream();
            OutputStream out2 = s2.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            for (OutputStream o : new OutputStream[]{out1, out2, pubOut}) {
                o.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
                o.flush();
            }
            readFrame(in1);
            readFrame(in2);
            readFrame(pubIn);
            // 两连接用**同一个** id:0 订阅同一目的地（STOMP 的 id 仅连接内唯一）
            send(out1, "SUBSCRIBE", "destination:/queue/hdr\nid:0\n", "");
            send(out2, "SUBSCRIBE", "destination:/queue/hdr\nid:0\n", "");

            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");
            String d1 = readFrame(in1);
            String d2 = readFrame(in2);
            assertTrue(d1.startsWith("MESSAGE"), "连接1 应收到（同 id 不应被连接2 覆盖）: " + d1);
            assertTrue(d2.startsWith("MESSAGE"), "连接2 应收到: " + d2);
        }
    }

    @Test
    @DisplayName("SUBSCRIBE 缺 destination：回 ERROR（带 receipt 也不挂起）")
    void subscribeMissingDestination() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SUBSCRIBE", "id:0\nreceipt:r-1\n", "");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("ERROR"), "缺 destination 应回 ERROR: " + reply);
        }
    }

    @Test
    @DisplayName("发布订阅：MESSAGE 带该订阅者自己的 subscription id（STOMP 1.2）")
    void pubSub_messageCarriesSubscriptionId() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:sub-9\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");

            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"));
            assertTrue(delivered.contains("subscription:sub-9"),
                "MESSAGE 应带该订阅者自己的 subscription id: " + delivered);
        }
    }

    @Test
    @DisplayName("未匹配交易返回 ERROR")
    void unknownDestination_error() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", PORT)) {
            socket.setSoTimeout(5000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SEND", "destination:/queue/not-registered\n", "x");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("ERROR"), "应回 ERROR: " + reply);
            assertTrue(reply.contains("not-registered"), "错误应含目的地: " + reply);
        }
    }

    @Test
    @DisplayName("SEND 缺 destination：回 ERROR（即便带 receipt）")
    void sendMissingDestination_error() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SEND", "receipt:r-1\n", "x");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("ERROR"), "缺 destination 应回 ERROR: " + reply);
            assertTrue(reply.contains("destination"), "错误应说明缺 destination: " + reply);
        }
    }

    @Test
    @DisplayName("未知命令：回 ERROR")
    void unknownCommand_error() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "BOGUS", "x:1\n", "");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("ERROR"), "未知命令应回 ERROR: " + reply);
            assertTrue(reply.contains("BOGUS"), "错误应含命令名: " + reply);
        }
    }

    @Test
    @DisplayName("事务命令带 receipt：回 RECEIPT（挡板不实现事务语义）")
    void transactionCommandWithReceipt_returnsReceipt() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "BEGIN", "receipt:t-1\n", "");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("RECEIPT"), "带 receipt 的 BEGIN 应回 RECEIPT: " + reply);
        }
    }

    @Test
    @DisplayName("DISCONNECT 带 receipt：先回 RECEIPT 再关闭连接")
    void disconnectWithReceipt_returnsReceipt() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "DISCONNECT", "receipt:d-1\n", "");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("RECEIPT"), "带 receipt 的 DISCONNECT 应先回 RECEIPT: " + reply);
            assertEquals(-1, in.read(), "随后连接应被服务端关闭");
        }
    }

    @Test
    @DisplayName("SEND 带 receipt：先回 RECEIPT，再回 MESSAGE")
    void sendWithReceipt_returnsReceipt() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SEND",
                "destination:/queue/account.query\nreply-to:/temp-queue/r1\nreceipt:rc-1\n", "{}");
            assertTrue(readFrame(in).startsWith("RECEIPT"), "SEND 带 receipt 应先回 RECEIPT");
            assertTrue(readFrame(in).startsWith("MESSAGE"), "随后回 MESSAGE");
        }
    }

    @Test
    @DisplayName("SUBSCRIBE 无 id 带 receipt：按连接标识兜底、回 RECEIPT")
    void subscribeWithoutId_usesChanId() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SUBSCRIBE", "destination:/queue/transfer.notify\nreceipt:sr-1\n", "");
            assertTrue(readFrame(in).startsWith("RECEIPT"), "SUBSCRIBE 带 receipt 应回 RECEIPT");
        }
    }

    @Test
    @DisplayName("reply-to 命中本连接订阅时，回包带该订阅的 subscription id")
    void replyToCarriesSubscription() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            // 先订阅临时队列，再带 reply-to 发消息（STOMP 请求-应答标准用法）
            send(out, "SUBSCRIBE", "destination:/temp-queue/r2\nid:rsub\n", "");
            send(out, "SEND", "destination:/queue/account.query\nreply-to:/temp-queue/r2\n", "{}");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("MESSAGE"), "应回 MESSAGE: " + reply);
            assertTrue(reply.contains("subscription:rsub"), "回包应带本连接该订阅的 id: " + reply);
        }
    }

    /** 建一个临时组：脚本抛异常，用于验证 MQ 的错误回包。 */
    private void writeBoomGroup() throws IOException {
        Path g = scriptRootDir.resolve("boom").resolve("t");
        Files.createDirectories(g);
        Files.writeString(g.resolve("transaction.yaml"),
            "destination: /queue/boom\nmain: main.groovy\nentry: execute\n");
        Files.writeString(g.resolve("main.groovy"),
            "void execute(request, response) { throw new RuntimeException('boom-mq') }\n");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(scriptRootDir.resolve("boom.zip")))) {
            try (var walk = Files.walk(scriptRootDir.resolve("boom"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        scriptRootDir.resolve("boom").relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
    }

    @Test
    @DisplayName("脚本抛异常：回 ERROR（交易执行失败）")
    void scriptThrows_errorFrame() throws Exception {
        writeBoomGroup();
        engine.scanAll();

        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SEND", "destination:/queue/boom\n", "x");
            String reply = readFrame(in);
            assertTrue(reply.startsWith("ERROR"), "脚本异常应回 ERROR: " + reply);
            // readFrame 逐字节转 char（ASCII 断言可靠；中文经 UTF-8 多字节会失真）——故断言脚本异常的 ASCII 片段
            assertTrue(reply.contains("boom-mq"), "错误应带上脚本异常信息: " + reply);
        }
    }

    @Test
    @DisplayName("matchTransaction(null) ⇒ null（空目的地不匹配任何交易）")
    void matchNullDestination() {
        assertNull(engine.matchTransaction(null), "空目的地应返回 null");
    }

    @Test
    @DisplayName("UNSUBSCRIBE 带 receipt：回 RECEIPT")
    void unsubscribeWithReceipt() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "SUBSCRIBE", "destination:/queue/transfer.notify\nid:s1\n", "");
            send(out, "UNSUBSCRIBE", "destination:/queue/transfer.notify\nid:s1\nreceipt:u-1\n", "");
            assertTrue(readFrame(in).startsWith("RECEIPT"), "UNSUBSCRIBE 带 receipt 应回 RECEIPT");
        }
    }

    @Test
    @DisplayName("UNSUBSCRIBE 仅带 id：只删含该 id 的订阅，其它目的地的订阅不受影响")
    void unsubscribeIdOnlyAcrossDestinations() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/hdr\nid:s1\n", "");
            send(subOut, "SUBSCRIBE", "destination:/queue/transfer.notify\nid:s2\n", "");
            // 仅按 id 退订 s1：遍历两目的地，只有 /queue/hdr 含该订阅键
            send(subOut, "UNSUBSCRIBE", "id:s1\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/transfer.notify\n", "x");

            assertTrue(readFrame(subIn).startsWith("MESSAGE"),
                "退订 s1 不应影响另一目的地的 s2 订阅");
        }
    }

    @Test
    @DisplayName("事务命令/DISCONNECT 无 receipt：不回 RECEIPT（按 STOMP 规范不确认）")
    void noReceiptNoConfirmation() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(3000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            send(out, "BEGIN", "x:1\n", "");        // 无 receipt ⇒ 不应答
            send(out, "DISCONNECT", "", "");        // 无 receipt ⇒ 不应答，直接关连接
            assertEquals(-1, in.read(), "无 receipt 时不应回 RECEIPT，服务端关闭连接");
        }
    }

    @Test
    @DisplayName("解码错误（超限 content-length）：处理器异常关闭连接")
    void decodeErrorClosesConnection() throws Exception {
        try (Socket s = new Socket("127.0.0.1", PORT)) {
            s.setSoTimeout(3000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            out.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            out.flush();
            readFrame(in);

            // 声明超限 content-length ⇒ 解码器抛异常 ⇒ exceptionCaught 关连接
            out.write("SEND\ndestination:/q\ncontent-length:99999999999\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            assertEquals(-1, in.read(), "解码异常后服务端应关闭连接");
        }
    }

    // ===== M-1：订阅端通配符 =====

    @Test
    @DisplayName("通配订阅（/queue/*）：SEND 到具体目的地可收到投递")
    void wildcardSubscription_singleStar() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/*\nid:w1\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            // /queue/hdr 已在 writeHeaderGroup 注册（交易精确路由没问题）
            send(pubOut, "SEND", "destination:/queue/hdr\n", "wild-1");

            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"), "通配订阅者应收到投递: " + delivered);
            assertTrue(delivered.contains("destination:/queue/hdr"),
                "MESSAGE 的 destination 应为 SEND 的实际目的地: " + delivered);
            assertTrue(delivered.contains("subscription:w1"),
                "应带通配订阅自己的 subscription id: " + delivered);
        }
    }

    @Test
    @DisplayName("通配订阅（/queue/**）：跨段匹配 queue 下全部层级")
    void wildcardSubscription_doubleStar() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(8000);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/**\nid:w2\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            // /queue/hdr 是两段之下的第三段（/queue/hdr），** 须跨段命中
            send(pubOut, "SEND", "destination:/queue/hdr\n", "wild-2");

            String delivered = readFrame(subIn);
            assertTrue(delivered.startsWith("MESSAGE"), "** 应跨段匹配: " + delivered);
        }
    }

    @Test
    @DisplayName("通配订阅不匹配的目的地不投递（/queue/* 不吃 /topic/...）")
    void wildcardSubscription_noCrossPrefix() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(1500);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/*\nid:w3\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");
            readFrame(subIn);   // /queue/hdr 命中：先收一条清空管道

            // 再发 /topic/hdr（交易也已注册? 未注册会回 ERROR——不影响订阅者侧断言）
            send(pubOut, "SEND", "destination:/queue/deep/hdr\n", "deep");
            assertThrows(java.net.SocketTimeoutException.class, () -> readFrame(subIn),
                "/queue/* 不应匹配 /queue/deep/hdr（* 不跨段）");
        }
    }

    @Test
    @DisplayName("退订通配订阅后不再投递")
    void unsubscribeWildcard() throws Exception {
        writeHeaderGroup();
        engine.scanAll();

        try (Socket sub = new Socket("127.0.0.1", PORT);
             Socket pub = new Socket("127.0.0.1", PORT)) {
            sub.setSoTimeout(1500);
            pub.setSoTimeout(5000);
            InputStream subIn = sub.getInputStream();
            OutputStream subOut = sub.getOutputStream();
            InputStream pubIn = pub.getInputStream();
            OutputStream pubOut = pub.getOutputStream();

            subOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            subOut.flush();
            readFrame(subIn);
            send(subOut, "SUBSCRIBE", "destination:/queue/*\nid:w4\n", "");
            send(subOut, "UNSUBSCRIBE", "destination:/queue/*\nid:w4\n", "");

            pubOut.write("CONNECT\naccept-version:1.2\n\n\0".getBytes(StandardCharsets.UTF_8));
            pubOut.flush();
            readFrame(pubIn);
            send(pubOut, "SEND", "destination:/queue/hdr\n", "x");

            assertThrows(java.net.SocketTimeoutException.class, () -> readFrame(subIn),
                "退订通配订阅后不应再投递");
        }
    }
}
