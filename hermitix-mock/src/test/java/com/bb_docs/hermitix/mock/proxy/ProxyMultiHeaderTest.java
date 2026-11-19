package com.bb_docs.hermitix.mock.server.proxy;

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

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同名请求头**多值**转发：客户端发两个 `x-multi`，上游应收到两个。
 *
 * <p>HTTP 允许多个同名头（Cookie/Accept 常见）。`flatHeaders` 若只取首值，
 * 就是丢数据——对"完整记录报文"的工具是缺陷。
 */
class ProxyMultiHeaderTest {

    @TempDir
    Path tempRoot;

    private final List<String> hits = new CopyOnWriteArrayList<>();
    private NioEventLoopGroup up;

    @Test
    @DisplayName("同名请求头多值全量转发（Cookie/Accept 类）")
    void multiValueHeader() throws Exception {
        // 本地上游：把收到的所有 x-multi 头拼起来
        int upPort;
        try (ServerSocket s = new ServerSocket(0)) {
            upPort = s.getLocalPort();
        }
        up = new NioEventLoopGroup(2);
        new ServerBootstrap().group(up).channel(NioServerSocketChannel.class)
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast(new HttpServerCodec());
                    ch.pipeline().addLast(new HttpObjectAggregator(65536));
                    ch.pipeline().addLast(new SimpleChannelInboundHandler<FullHttpRequest>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest r) {
                            hits.add("x-multi=" + r.headers().getAll("x-multi"));
                            byte[] b = "OK".getBytes(StandardCharsets.UTF_8);
                            DefaultFullHttpResponse resp = new DefaultFullHttpResponse(
                                HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(b));
                            resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, b.length);
                            ctx.writeAndFlush(resp);
                        }
                    });
                }
            }).bind(new InetSocketAddress("127.0.0.1", upPort)).sync();

        int proxyPort;
        try (ServerSocket s = new ServerSocket(0)) {
            proxyPort = s.getLocalPort();
        }
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Path txDir = root.resolve("g").resolve("multi");
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), """
            method: GET
            path: /api/multi
            upstream:
              scheme: http
              host: 127.0.0.1
              port: %d
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """.formatted(upPort));
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            for (Path f : new Path[]{txDir.resolve("transaction.yaml"), txDir.resolve("main.groovy")}) {
                zf.putNextEntry(new java.util.zip.ZipEntry("multi/" + f.getFileName()));
                zf.write(Files.readAllBytes(f));
                zf.closeEntry();
            }
        }

        System.setProperty("hermitix.proxyServer.scriptDir", root.toString());
        ProxyServerStarter proxy = new ProxyServerStarter(proxyPort);
        proxy.start();
        try {
            long end = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < end) {
                try (var s = new Socket("127.0.0.1", proxyPort)) {
                    break;
                } catch (Exception e) {
                    Thread.sleep(100);
                }
            }
            Thread.sleep(1500);   // 等首扫注册路由

            // 裸 socket 发两个同名头（HttpURLConnection 不让发重复头）
            try (Socket s = new Socket("127.0.0.1", proxyPort)) {
                OutputStream os = s.getOutputStream();
                String req = "GET /api/multi HTTP/1.1\r\n"
                    + "Host: 127.0.0.1\r\n"
                    + "x-multi: one\r\n"
                    + "x-multi: two\r\n"
                    + "Connection: close\r\n\r\n";
                os.write(req.getBytes(StandardCharsets.US_ASCII));
                os.flush();
                s.getInputStream().readAllBytes();
            }
            Thread.sleep(1000);
            assertEquals(1, hits.size(), "上游应收到一次请求");
            assertTrue(hits.get(0).contains("[one, two]") || hits.get(0).contains("[one,two]"),
                "同名多值头应全量转发，实际: " + hits);
        } finally {
            proxy.stop();
            up.shutdownGracefully();
            System.clearProperty("hermitix.proxyServer.scriptDir");
        }
    }
}
