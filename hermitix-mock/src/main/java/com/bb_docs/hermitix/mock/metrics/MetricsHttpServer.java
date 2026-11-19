package com.bb_docs.hermitix.mock.server.metrics;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.CharsetUtil;
import io.netty.util.concurrent.DefaultThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 监控 HTTP 端点（拉取式，与挡板主服务同进程、独立端口）：
 * <ul>
 *   <li>{@code GET /metrics} —— Prometheus 文本格式（{@code text/plain; version=0.0.4}）</li>
 *   <li>{@code GET /status} —— 进程级聚合 JSON（便于人工/脚本查看）</li>
 * </ul>
 * 极简：单事件循环组 + HTTP 编解码，不挂挡板脚本链。
 */
public final class MetricsHttpServer {

    private static final Logger log = LoggerFactory.getLogger(MetricsHttpServer.class);
    private static final String PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private final int port;
    private final Metrics metrics;
    /** 绑定地址（null/空 = 通配 0.0.0.0，与历史行为一致）。见 {@link #MetricsHttpServer(int, Metrics, String)}。 */
    private final String bindHost;
    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private Channel channel;

    public MetricsHttpServer(int port, Metrics metrics) {
        this(port, metrics, null);
    }

    /**
     * @param bindHost 绑定地址：null/空 = 通配（0.0.0.0，历史行为）；
     *                  "127.0.0.1" = 只听本机（容器/K8s 里这样配则外部抓不到，见《04》§3.5 的注）；
     *                  也可填具体网卡 IP。
     */
    public MetricsHttpServer(int port, Metrics metrics, String bindHost) {
        this.port = port;
        this.metrics = metrics;
        this.bindHost = (bindHost == null || bindHost.isBlank()) ? null : bindHost.trim();
    }

    /** 绑定端口并返回（不阻塞）。 */
    public void start() throws InterruptedException {
        // 使用更合理的线程池大小：boss线程1个足够，worker线程基于CPU核心数
        int workerThreads = Math.max(2, Runtime.getRuntime().availableProcessors() / 2);
        this.bossGroup = new NioEventLoopGroup(1, new DefaultThreadFactory("metrics-boss"));
        this.workerGroup = new NioEventLoopGroup(workerThreads, new DefaultThreadFactory("metrics-worker"));
        ServerBootstrap b = new ServerBootstrap();
        b.group(bossGroup, workerGroup)
            .channel(NioServerSocketChannel.class)
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ch.pipeline().addLast(new HttpServerCodec());
                    ch.pipeline().addLast(new HttpObjectAggregator(8192));
                    ch.pipeline().addLast(new MetricsHandler());
                }
            });
        try {
            this.channel = (bindHost == null ? b.bind(port) : b.bind(bindHost, port)).sync().channel();
        } catch (Exception ex) {
            // 绑定失败（如端口被占用）：**先关掉刚建的两个线程组再抛**——否则这两个组
            // 不会随异常关闭（上层 AbstractServerStarter 只记日志不调 stop），进程里留下泄漏线程。
            log.error("端口 {} 已被占用或无法绑定，监控端点启动失败", port, ex);
            stop();
            throw ex;
        }
        String shown = (bindHost == null ? "0.0.0.0" : bindHost) + ":" + port;
        log.info("监控端点已启动: http://{}/metrics（实例: {}）", shown, metrics.instance());
    }

    /** 关闭监听与线程组。 */
    public void stop() {
        if (channel != null) {
            // **确定性释放**：close()/shutdownGracefully() 都是异步的——不等待就在这里返回，
            // 监听套接字可能仍被登记，下一个同端口 bind 会撞 Address already in use
            // （Netty 4.2 + JDK25 下 4.1 时代的时序侥幸不再成立，集成测试抓到）。见 adr/D6。
            channel.close().syncUninterruptibly();
            channel.closeFuture().syncUninterruptibly();
            channel = null;
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
            workerGroup = null;
        }
    }

    /** 处理 /metrics 与 /status。 */
    final class MetricsHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) throws Exception {
            String path = req.uri();
            int q = path.indexOf('?');
            if (q >= 0) {
                path = path.substring(0, q);
            }
            if (!HttpMethod.GET.equals(req.method())) {
                respond(ctx, HttpResponseStatus.METHOD_NOT_ALLOWED, "text/plain; charset=utf-8",
                    "只支持 GET");
                return;
            }
            switch (path) {
                case "/metrics" -> respond(ctx, HttpResponseStatus.OK, PROMETHEUS_CONTENT_TYPE,
                    metrics.toPrometheus());
                case "/status" -> respond(ctx, HttpResponseStatus.OK, "application/json; charset=utf-8",
                    statusJson());
                default -> respond(ctx, HttpResponseStatus.NOT_FOUND, "text/plain; charset=utf-8",
                    "未找到: " + path + "（可用: /metrics, /status）");
            }
        }

        private String statusJson() throws Exception {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("mode", metrics.mode());
            m.put("instance", metrics.instance());
            m.putAll(metrics.snapshot());
            return Json.MAPPER.writeValueAsString(m);
        }

        private void respond(ChannelHandlerContext ctx, HttpResponseStatus status,
                            String contentType, String body) {
            byte[] bytes = body.getBytes(CharsetUtil.UTF_8);
            FullHttpResponse resp = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
            resp.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
            resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
            ctx.writeAndFlush(resp);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.warn("监控端点异常", cause);
            ctx.close();
        }
    }
}
