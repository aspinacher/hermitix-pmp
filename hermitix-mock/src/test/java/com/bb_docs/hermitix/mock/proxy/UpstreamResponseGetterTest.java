package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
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
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 观测阶段「读上游响应」四个 API 的契约守卫。
 *
 * <p>为什么单独立类：这四个方法是《挡板运行时/06》§4 脚本契约表里承诺的只读 API——
 * {@code isUpstreamOk()} / {@code getUpstreamBody()} / {@code getUpstreamHeader(n)} /
 * {@code getUpstreamHeaders()}——但覆盖率数据显示**前三个零调用点**，第四个同样没有。
 * 观测脚本是代理挡板的核心用途（读上游响应、按内容改写客户端响应），
 * 这批 API 全线无守卫，任何退化都不会有测试响。
 *
 * <p>做法：脚本把这些值读出来、拼进客户端响应体，测试经客户端读回来——
 * 不需要在测试里直接调 Java 方法，而是验证**脚本视角可见**的值。
 */
class UpstreamResponseGetterTest {

    @TempDir
    Path tempRoot;

    private NioEventLoopGroup upGroup;
    private int upstreamPort;

    /**
     * 起一个会返回**多值同名头**的上游——这是 {@code getUpstreamHeader}/`getUpstreamHeaders`
     * 必须分开的前提（取首个 vs 取全量）。
     */
    private void startUpstream() throws InterruptedException {
        try (ServerSocket s = new ServerSocket(0)) {
            upstreamPort = s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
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
                            byte[] body = "UPSTREAM_PAYLOAD".getBytes(StandardCharsets.UTF_8);
                            DefaultFullHttpResponse r = new DefaultFullHttpResponse(
                                HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(body));
                            r.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.length);
                            r.headers().set("x-single", "first");
                            r.headers().add("x-multi", "v1");
                            r.headers().add("x-multi", "v2");
                            r.headers().add("x-multi", "v3");
                            ctx.writeAndFlush(r);
                        }
                    });
                }
            }).bind(new java.net.InetSocketAddress("127.0.0.1", upstreamPort)).sync();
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
            if (listening
                && ((ProxyGroovyScriptEngine) starter.scriptEngine()).isHotReloadStarted()) {
                return starter;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("代理端口/路由未就绪: " + port);
    }

    private String httpGet(int port, String path) throws Exception {
        var conn = (java.net.HttpURLConnection) new java.net.URI(
            "http://127.0.0.1:" + port + path).toURL().openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        int code = conn.getResponseCode();
        var in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = in != null ? new String(in.readAllBytes(), StandardCharsets.UTF_8) : "";
        conn.disconnect();
        return body;
    }

    @org.junit.jupiter.api.AfterEach
    void cleanup() {
        System.clearProperty("hermitix.proxyServer.scriptDir");
        if (upGroup != null) {
            upGroup.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("观测脚本读上游响应：isUpstreamOk/getUpstreamBody/getUpstreamHeader/getUpstreamHeaders")
    void scriptReadsAllUpstreamGetters() throws Exception {
        startUpstream();
        int proxyPort = TestFixtures.freePort();
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);

        // 脚本把四个 API 的返回值拼成客户端响应体，测试经客户端读回来校验——
        // 语义上等价于"脚本能读到什么"，且不需要在 Java 测试里直接碰 protected/包内 API。
        TxFixtures.tx(root, "g", "readers")
                .method("GET").path("/api/readers")
                .yamlLines("""
                    upstream:
                      scheme: http
                      host: 127.0.0.1
                      port: %d
                    record:
                      enabled: false
                    """.formatted(upstreamPort))
                .script("""
            void execute(request, response) {
                def sb = new StringBuilder()
                sb.append("ok=").append(response.isUpstreamOk())
                sb.append("|body=").append(new String(response.getUpstreamBody(), "UTF-8"))
                sb.append("|single=").append(response.getUpstreamHeader("x-single"))
                sb.append("|multiFirst=").append(response.getUpstreamHeader("x-multi"))
                def all = response.getUpstreamHeaders().get("x-multi")
                sb.append("|multiAll=").append(all == null ? "" : all.join(","))
                sb.append("|missing=").append(response.getUpstreamHeader("x-nope"))
                response.setPayloadText(sb.toString())
            }
              """)
                .write();
        ZipFixtures.zipGroup(root, "g", "readers");

        ProxyServerStarter proxy = startProxy(proxyPort, root);
        try {
            String got = httpGet(proxyPort, "/api/readers");
            assertTrue(got.contains("ok=true"), "isUpstreamOk 应为 true，实际: " + got);
            assertTrue(got.contains("body=UPSTREAM_PAYLOAD"),
                "getUpstreamBody 应拿到上游体，实际: " + got);
            assertTrue(got.contains("single=first"),
                "getUpstreamHeader 应取到同名单值，实际: " + got);
            assertTrue(got.contains("multiFirst=v1"),
                "getUpstreamHeader 取多值头的**首个**值，实际: " + got);
            assertTrue(got.contains("multiAll=v1,v2,v3"),
                "getUpstreamHeaders 应拿全量（多值不能被压成单个），实际: " + got);
            assertTrue(got.contains("missing=null"),
                "不存在的头应返回 null（不能抛异常），实际: " + got);
        } finally {
            proxy.stop();
        }
    }
}