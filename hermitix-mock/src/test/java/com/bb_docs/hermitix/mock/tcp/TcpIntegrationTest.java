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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP 真实网络集成测试：
 * 启动真实 TCP Server（TcpServerBootstrap，共享线程池注入），
 * 使用 Netty 客户端连接，验证固定头部协议 → 端口路由 → Groovy 脚本执行 → 编码响应的完整链路。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>多端口共用一套共享 EventLoopGroup 且都正常工作</li>
 *   <li>脚本未变更缓存：同一交易多次执行结果一致</li>
 * </ul>
 */
class TcpIntegrationTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private TcpGroovyScriptEngine engine;
    private NioEventLoopGroup clientGroup;
    private EventLoopGroup sharedBoss;
    private EventLoopGroup sharedWorker;
    private final List<TcpServerBootstrap> servers = new ArrayList<>();
    /** 请求级统计（埋点）：多端口共用一个（同一进程 = 同一实例）。 */
    private final com.bb_docs.hermitix.mock.server.base.Metrics runtimeStats =
        new com.bb_docs.hermitix.mock.server.base.Metrics("test", "test", "0");

    // 使用高端口避免冲突
    private static final int PORT_1 = 28601;
    private static final int PORT_2 = 28602;

    @BeforeEach
    void setUp() throws IOException {
        // 创建测试脚本目录
        scriptRootDir = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(scriptRootDir);

        // 复制项目中 pack.zip、echo.zip 和 _common.zip
        Path projectScriptsDir = Path.of("scripts/tcpServer").toAbsolutePath();
        Files.copy(projectScriptsDir.resolve("pack.zip"), scriptRootDir.resolve("pack.zip"));
        Files.copy(projectScriptsDir.resolve("echo.zip"), scriptRootDir.resolve("echo.zip"));
        Files.copy(projectScriptsDir.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));

        // 初始化引擎并扫描（注册 pack、echo 两组路由）
        engine = new TcpGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        clientGroup = new NioEventLoopGroup(1);
        // 模拟 TcpServerStarter：创建一套共享线程组，所有端口共用
        sharedBoss = new NioEventLoopGroup(1, new DefaultThreadFactory("test-tcp-boss"));
        sharedWorker = new NioEventLoopGroup(2, new DefaultThreadFactory("test-tcp-worker"));
    }

    @AfterEach
    void tearDown() {
        for (TcpServerBootstrap s : servers) {
            s.shutdown();
        }
        servers.clear();
        if (clientGroup != null) {
            // **确定性排空**：见 adr/D6——shutdownGracefully() 默认异步，客户端/子连接未关尽，
            // 下一用例同端口 bind 撞 Address already in use（JDK25/Windows）。
            clientGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (sharedBoss != null) {
            sharedBoss.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (sharedWorker != null) {
            sharedWorker.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
        if (engine != null) {
            engine.close();
        }
    }

    /** 以共享线程池启动一个 TCP Server，端口路由到指定组。 */
    private TcpServerBootstrap startServer(int port, String group) {
        TcpServerBootstrap server = new TcpServerBootstrap(
            port, engine, sharedBoss, sharedWorker,
            group,
            "fixed-header", java.util.Map.of("maxBodyLength", 1048576),
            "port", java.util.Map.of("portMapping", java.util.Map.of(port, group)),
            new com.bb_docs.hermitix.mock.server.base.ScriptExecutor(), runtimeStats);
        servers.add(server);
        Thread t = new Thread(() -> {
            try {
                server.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "test-tcp-" + port);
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
        assertTrue(server.isStarted(), "TCP Server 端口 " + port + " 应在 5 秒内启动");
        return server;
    }

    /** 连接服务器并发送固定头部包，返回响应 payload。 */
    private String sendAndReceive(int port, int cmdId, String payloadText) throws Exception {
        BlockingQueue<String> responses = new LinkedBlockingQueue<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        java.nio.ByteBuffer accumulator = java.nio.ByteBuffer.allocate(65536);

        Bootstrap b = new Bootstrap();
        b.group(clientGroup)
            .channel(NioSocketChannel.class)
            .handler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast(new SimpleChannelInboundHandler<ByteBuf>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, ByteBuf msg) {
                            byte[] chunk = new byte[msg.readableBytes()];
                            msg.readBytes(chunk);
                            accumulator.put(chunk);

                            int total = accumulator.position();
                            if (total < FixedHeaderCodec.HEADER_SIZE) {
                                return;
                            }
                            int length = accumulator.getInt(FixedHeaderCodec.HEADER_SIZE - 4);
                            if (total < FixedHeaderCodec.HEADER_SIZE + length) {
                                return;
                            }
                            byte[] body = new byte[length];
                            accumulator.position(FixedHeaderCodec.HEADER_SIZE);
                            accumulator.get(body);
                            try {
                                responses.put(new String(body, StandardCharsets.UTF_8));
                            } catch (InterruptedException ignored) {}
                            ctx.close();
                        }

                        @Override
                        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                            error.set(cause);
                            ctx.close();
                        }
                    });
                }
            });

        Channel ch = b.connect("127.0.0.1", port).sync().channel();

        byte[] body = payloadText.getBytes(StandardCharsets.UTF_8);
        ByteBuf request = Unpooled.buffer();
        request.writeShort(FixedHeaderCodec.MAGIC);
        request.writeByte(FixedHeaderCodec.VERSION);
        request.writeByte(cmdId);
        request.writeInt(body.length);
        request.writeBytes(body);

        ch.writeAndFlush(request).sync();
        ch.closeFuture().sync(); // 等待服务器关闭连接

        if (error.get() != null) {
            throw new AssertionError("客户端异常", error.get());
        }
        return responses.poll(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("共享线程池：两个端口共用一套 EventLoopGroup 且都正常工作")
    void testShared_multiPort_sharedPool() throws Exception {
        TcpServerBootstrap s1 = startServer(PORT_1, "pack");
        TcpServerBootstrap s2 = startServer(PORT_2, "echo");

        // 验证两个端口确实共用同一套线程组
        assertSame(sharedBoss, s1.getBossGroup(), "端口1应使用共享 boss 线程组");
        assertSame(sharedWorker, s1.getWorkerGroup(), "端口1应使用共享 worker 线程组");
        assertSame(sharedBoss, s2.getBossGroup(), "端口2应使用共享 boss 线程组");
        assertSame(sharedWorker, s2.getWorkerGroup(), "端口2应使用共享 worker 线程组");

        // 两个端口同时工作
        String r1 = sendAndReceive(PORT_1, 100, "shared1");
        String r2 = sendAndReceive(PORT_2, 200, "shared2");

        assertEquals("ECHO:shared1", r1, "共享池下 pack 应正常回显");
        assertEquals("SHARED2", r2, "共享池下 echo 应收大写");
    }

    @Test
    @DisplayName("单端口：pack 交易 Echo")
    void testSinglePort_packEcho() throws Exception {
        startServer(PORT_1, "pack");
        String response = sendAndReceive(PORT_1, 100, "hello-pack");
        assertEquals("ECHO:hello-pack", response, "pack 交易应回显 ECHO: 前缀");
    }

    @Test
    @DisplayName("脚本未变更缓存：同一交易多次执行结果一致")
    void testRepeatedExecution_sameResult() throws Exception {
        startServer(PORT_1, "pack");
        String r1 = sendAndReceive(PORT_1, 100, "repeat");
        String r2 = sendAndReceive(PORT_1, 100, "repeat");
        assertEquals(r1, r2, "同一输入应得到相同结果");
        assertEquals("ECHO:repeat", r1);
    }
}