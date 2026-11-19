package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.SelfSignedCertificate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 代理上游 TLS 集成测试（M07）：Netty {@link SelfSignedCertificate} 起本地 HTTPS 上游，
 * {@code forward} 真握手（信任策略走 trustFile=自签证书 PEM）。
 * 反向验证：不带 trustFile（JVM 默认信任）时自签上游必须**握手失败**——证明信任策略真在管事。
 */
class UpstreamTlsTest {

    private EventLoopGroup group;
    private Channel serverChannel;
    private SelfSignedCertificate cert;
    private int port;
    /** 环境探测：netty 自签证书生成依赖 JDK 内部 API（部分 JDK/环境不可用）——不可用时真握手测试跳过。 */
    private boolean certAvailable;

    @BeforeEach
    void setUp() {
        group = new NioEventLoopGroup(1);
        try {
            cert = new SelfSignedCertificate();
            certAvailable = true;
        } catch (Throwable t) {
            certAvailable = false;   // 环境不支持自签（真握手留 e2e/真实环境验证，见 M07 文档）
            return;
        }
        try {
            SslContext serverSsl = SslContextBuilder.forServer(cert.certificate(), cert.privateKey()).build();
            serverChannel = new ServerBootstrap()
                .group(group)
                .channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<Channel>() {
                    @Override
                    protected void initChannel(Channel ch) {
                        ChannelPipeline p = ch.pipeline();
                        p.addLast(serverSsl.newHandler(ch.alloc()));
                        p.addLast(new HttpServerCodec());
                        p.addLast(new HttpObjectAggregator(65536));
                        p.addLast(new io.netty.channel.SimpleChannelInboundHandler<FullHttpRequest>() {
                            @Override
                            protected void channelRead0(io.netty.channel.ChannelHandlerContext ctx, FullHttpRequest req) {
                                ctx.writeAndFlush(new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,
                                    HttpResponseStatus.OK, io.netty.buffer.Unpooled.wrappedBuffer(
                                    "TLS_UPSTREAM_OK".getBytes(StandardCharsets.UTF_8))));
                                ctx.close();
                            }
                        });
                    }
                })
                .bind(0)
                .sync()
                .channel();
            port = ((java.net.InetSocketAddress) serverChannel.localAddress()).getPort();
        } catch (Exception e) {
            certAvailable = false;
        }
    }

    @AfterEach
    void tearDown() {
        if (serverChannel != null) {
            serverChannel.close();
        }
        if (group != null) {
            group.shutdownGracefully(0, 100, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }

    @Test
    @DisplayName("https 上游 + trustFile（自签 PEM）：真 TLS 握手并收到上游响应")
    void tlsUpstreamWithTrustFile() {
        org.junit.jupiter.api.Assumptions.assumeTrue(certAvailable,
            "环境无法生成自签证书——真 TLS 握手留 e2e/真实环境验证（M07）");
        Upstream upstream = new Upstream("https", "127.0.0.1", port, 3000, 5000,
            cert.certificate().getAbsolutePath());
        UpstreamClient.Result r = UpstreamClient.forward(group, upstream, "GET",
            upstream.target("/pay"), Map.of(), new byte[0]);
        assertTrue(r.ok(), "TLS 转发应成功: " + r.error());
        assertEquals(200, r.status());
        assertEquals("TLS_UPSTREAM_OK", new String(r.body(), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("反向验证：不带 trustFile（JVM 默认信任）对自签上游 ⇒ 握手失败（信任策略有牙）")
    void selfSignedFailsWithDefaultTrust() {
        org.junit.jupiter.api.Assumptions.assumeTrue(certAvailable,
            "环境无法生成自签证书——真 TLS 握手留 e2e/真实环境验证（M07）");
        Upstream upstream = new Upstream("https", "127.0.0.1", port, 3000, 5000, null);
        UpstreamClient.Result r = UpstreamClient.forward(group, upstream, "GET",
            upstream.target("/pay"), Map.of(), new byte[0]);
        assertFalse(r.ok(), "JVM 默认信任不应接受自签证书（否则信任策略是摆设）");
        assertTrue(r.error() != null && (r.error().contains("PKIX") || r.error().contains("certificate")
            || r.error().contains("Certificate") || r.error().contains("handshake") || r.error().contains("异常")),
            "失败原因应与证书校验相关: " + r.error());
    }

    @Test
    @DisplayName("SslContext 缓存：默认信任复用；同 PEM 复用；文件不存在构建失败")
    void sslContextCached() throws Exception {
        var m = UpstreamClient.class.getDeclaredMethod("sslContext", String.class);
        m.setAccessible(true);
        assertSame(m.invoke(null, new Object[]{null}), m.invoke(null, new Object[]{null}),
            "JVM 默认信任应缓存复用");
        assertThrows(Exception.class, () -> m.invoke(null, "no-such-trust.pem"),
            "信任文件不存在应构建失败");
        org.junit.jupiter.api.Assumptions.assumeTrue(certAvailable,
            "环境无法生成自签证书——PEM 缓存路径留真实环境验证");
        String pem = cert.certificate().getAbsolutePath();
        assertSame(m.invoke(null, pem), m.invoke(null, pem), "同 trustFile 应复用缓存");
    }

    @Test
    @DisplayName("Upstream 工厂与解析：of() 的 trustFile 默认 null；yaml 可配 trustFile")
    void trustFileWiring() {
        Upstream scripted = Upstream.of("10.1.2.3", 8443, "https");
        assertNotNull(scripted);
        assertNull(scripted.trustFile(), "脚本侧工厂默认 JVM 信任");
        assertEquals("https", scripted.scheme());

        Upstream fromYaml = ProxyGroovyScriptEngine.parseUpstream(Map.of(
            "host", "10.1.2.3", "port", 8443, "scheme", "https",
            "trustFile", "certs/upstream-ca.pem"));
        assertNotNull(fromYaml);
        assertEquals("certs/upstream-ca.pem", fromYaml.trustFile(), "yaml 的 trustFile 应被解析");
        // 多值头 Result 语义回归（构造器形态不变）
        assertNotNull(new UpstreamClient.Result(true, 200, Map.of("H", List.of("v")), new byte[0], null));
    }
}
