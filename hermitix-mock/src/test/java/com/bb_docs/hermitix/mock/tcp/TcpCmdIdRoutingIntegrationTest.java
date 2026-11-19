package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.codec.FixedHeaderCodec;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP **cmdId 路由**真实端口集成测试：同**一组内多个交易**按 cmdId 区分，走 CmdIdRouteStrategy。
 * （此前集成测试只覆盖端口路由——一组一交易。）
 */
class TcpCmdIdRoutingIntegrationTest {

    @TempDir
    Path tempRoot;

    private static final int PORT = 28603;

    private TcpGroovyScriptEngine engine;
    private NioEventLoopGroup clientGroup;
    private EventLoopGroup sharedBoss;
    private EventLoopGroup sharedWorker;
    private TcpServerBootstrap server;

    @BeforeEach
    void setUp() throws Exception {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        // 组 "multi"：两个交易，分别 cmdId 100 / 200
        zip(root.resolve("multi.zip"), java.util.Map.of(
            "t100/transaction.yaml", "cmdId: 100\nmain: main.groovy\nentry: execute",
            "t100/main.groovy", script("T100"),
            "t200/transaction.yaml", "cmdId: 200\nmain: main.groovy\nentry: execute",
            "t200/main.groovy", script("T200")));

        engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        clientGroup = new NioEventLoopGroup(1);
        sharedBoss = new NioEventLoopGroup(1, new DefaultThreadFactory("test-cmd-boss"));
        sharedWorker = new NioEventLoopGroup(2, new DefaultThreadFactory("test-cmd-worker"));

        server = new TcpServerBootstrap(PORT, engine, sharedBoss, sharedWorker, "multi",
            "fixed-header", java.util.Map.of("maxBodyLength", 1048576),
            "cmdId", java.util.Map.of(),   // ← cmdId 路由策略
            new com.bb_docs.hermitix.mock.server.base.ScriptExecutor(),
            new com.bb_docs.hermitix.mock.server.base.Metrics("test", "test", "0"));
        Thread t = new Thread(() -> {
            try {
                server.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "test-cmd-" + PORT);
        t.setDaemon(true);
        t.start();
        long deadline = System.currentTimeMillis() + 5000;
        while (!server.isStarted() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(server.isStarted(), "TCP 应启动");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.shutdown();
        }
        if (clientGroup != null) {
            clientGroup.shutdownGracefully();
        }
        if (sharedBoss != null) {
            sharedBoss.shutdownGracefully();
        }
        if (sharedWorker != null) {
            sharedWorker.shutdownGracefully();
        }
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("组内多交易：cmdId 100/200 各命中自己的脚本；未注册 cmdId 返回 ERROR")
    void routesByCmdId() throws Exception {
        assertEquals("T100", sendAndReceive(100, "x"), "cmdId 100 应命中 t100");
        assertEquals("T200", sendAndReceive(200, "x"), "cmdId 200 应命中 t200");

        String unknown = sendAndReceive(999, "x");
        assertNotNull(unknown);
        assertTrue(unknown.startsWith("ERROR"), "未注册 cmdId 应回 ERROR: " + unknown);
    }

    // ===== 辅助 =====

    private static String script(String marker) {
        return "import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext\n"
            + "import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext\n"
            + "void execute(TcpRequestContext request, TcpResponseContext response) { "
            + "response.setPayloadText('" + marker + "') }";
    }

    private static void zip(Path zip, java.util.Map<String, String> files) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (var e : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }

    /** 连接、发一帧 fixed-header（msgType=cmdId）、读回响应体。 */
    private String sendAndReceive(int cmdId, String payloadText) throws Exception {
        BlockingQueue<String> responses = new LinkedBlockingQueue<>();
        java.nio.ByteBuffer acc = java.nio.ByteBuffer.allocate(65536);
        Bootstrap b = new Bootstrap();
        b.group(clientGroup).channel(NioSocketChannel.class)
            .handler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast(new SimpleChannelInboundHandler<ByteBuf>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, ByteBuf msg) {
                            byte[] chunk = new byte[msg.readableBytes()];
                            msg.readBytes(chunk);
                            acc.put(chunk);
                            int total = acc.position();
                            if (total < FixedHeaderCodec.HEADER_SIZE) {
                                return;
                            }
                            int length = acc.getInt(FixedHeaderCodec.HEADER_SIZE - 4);
                            if (total < FixedHeaderCodec.HEADER_SIZE + length) {
                                return;
                            }
                            byte[] body = new byte[length];
                            acc.position(FixedHeaderCodec.HEADER_SIZE);
                            acc.get(body);
                            try {
                                responses.put(new String(body, StandardCharsets.UTF_8));
                            } catch (InterruptedException ignored) {
                            }
                            ctx.close();
                        }
                    });
                }
            });
        Channel ch = b.connect("127.0.0.1", PORT).sync().channel();
        byte[] body = payloadText.getBytes(StandardCharsets.UTF_8);
        ByteBuf request = Unpooled.buffer();
        request.writeShort(FixedHeaderCodec.MAGIC);
        request.writeByte(FixedHeaderCodec.VERSION);
        request.writeByte(cmdId);
        request.writeInt(body.length);
        request.writeBytes(body);
        ch.writeAndFlush(request).sync();
        ch.closeFuture().sync();
        return responses.poll(5, TimeUnit.SECONDS);
    }
}
