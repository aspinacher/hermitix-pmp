package com.bb_docs.hermitix.orbit.server;

import com.bb_docs.hermitix.orbit.web.RawHttp;
import com.bb_docs.hermitix.orbit.web.RequestHandler;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Netty HTTP 引擎（**默认引擎**，规范 §4）：Boss/Worker EventLoopGroup 分离 +
 * {@code HttpServerCodec} + {@link HttpObjectAggregator}（聚合上限防 OOM）+ 文本压缩 +
 * 业务处理器；业务逻辑**投虚拟线程**执行，EventLoop 不阻塞。
 *
 * <p><b>管线</b>（每连接）：{@code IdleStateHandler(读空闲 75s) → IdleKiller → HttpServerCodec →
 * HttpObjectAggregator → TextGzipHandler → OrbitNettyHandler}。读空闲回收对 SSE 长连接豁免
 * （SSE 只有服务端→客户端的写，客户端不回数据，读空闲计时会误伤——SSE 连接自带 15s 心跳写）。</p>
 *
 * <p><b>停机（硬要求，hermitix-mock adr/D6）</b>：{@code close().syncUninterruptibly()} 同步等待
 * 监听套接字释放——Netty 4.2 + JDK25 下「异步 close 即返回」的时序侥幸失效，
 * 不等待会让「已停止」先于端口释放落地，快速重绑必撞 {@code Address already in use}；
 * 随后 {@code shutdownGracefully} 两个 EventLoopGroup 并同步排空。</p>
 *
 * <p><b>Expect: 100-continue</b>：由 {@link HttpObjectAggregator} 自动应答；
 * <b>半包/粘包</b>：由 codec 承担。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public final class NettyHttpServer {

    private static final Logger log = LoggerFactory.getLogger(NettyHttpServer.class);

    /** 请求体聚合上限（含 multipart 上传）：插件包为 MB 量级，200MB 是宽裕的防 OOM 上限。 */
    private static final int MAX_CONTENT_LENGTH = 200 * 1024 * 1024;

    /** keep-alive 连接的读空闲回收秒数（防慢/僵尸连接占用 worker；SSE 豁免，见 IdleKiller）。 */
    private static final int IDLE_SECONDS = 75;

    private NettyHttpServer() {
    }

    /** 起 Netty 引擎，返回已启动（端口已绑定）的服务句柄。 */
    public static OrbitServer start(int port, RequestHandler requestHandler) throws Exception {
        ExecutorService businessPool = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("orbit-http-", 0).factory());
        EventLoopGroup boss = new NioEventLoopGroup(1, r -> {
            Thread t = new Thread(r, "orbit-netty-boss");
            t.setDaemon(true);
            return t;
        });
        EventLoopGroup worker = new NioEventLoopGroup(0, r -> {
            Thread t = new Thread(r, "orbit-netty-worker");
            t.setDaemon(true);
            return t;
        });
        ServerBootstrap bootstrap = new ServerBootstrap();
        bootstrap.group(boss, worker)
                .channel(NioServerSocketChannel.class)
                .option(ChannelOption.SO_BACKLOG, 1024)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childOption(ChannelOption.SO_KEEPALIVE, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast("idle", new IdleStateHandler(IDLE_SECONDS, 0, 0))
                                .addLast("idle-killer", new IdleKiller())
                                .addLast("codec", new HttpServerCodec())
                                .addLast("aggregator", new HttpObjectAggregator(MAX_CONTENT_LENGTH))
                                .addLast("gzip", new TextGzipHandler())
                                .addLast("business", new OrbitNettyHandler(requestHandler, businessPool));
                    }
                });
        Channel serverChannel = bootstrap.bind(port).sync().channel();
        int bound = ((InetSocketAddress) serverChannel.localAddress()).getPort();
        log.info("Netty 引擎已启动：http://localhost:{}（boss/worker 分离，业务跑虚拟线程）", bound);
        return new NettyOrbitServer(serverChannel, boss, worker, businessPool, bound);
    }

    /** OrbitServer 的 Netty 包装：停机 = 同步关监听 + 排空线程组（D6 硬要求）。 */
    private record NettyOrbitServer(Channel serverChannel, EventLoopGroup boss, EventLoopGroup worker,
                                    ExecutorService businessPool, int port) implements OrbitServer {

        private static final Logger log = LoggerFactory.getLogger(NettyOrbitServer.class);

        @Override
        public void stop() {
            log.info("正在停止 Netty 引擎，端口 {}", port);
            // 1) 同步等待监听套接字释放——停了就必须真的让出端口（adr/D6）
            serverChannel.close().syncUninterruptibly();
            // 2) 排空 EventLoopGroup（quietPeriod 0：无新事件即关，最多等 2s）
            boss.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
            worker.shutdownGracefully(0, 2, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
            businessPool.shutdown();
            log.info("Netty 引擎已停止，端口 {} 已释放", port);
        }
    }

    /** 读空闲回收（@Sharable 语义由「每连接 new 一个」保证，无共享状态）：SSE 连接豁免。 */
    private static final class IdleKiller extends io.netty.channel.ChannelInboundHandlerAdapter {

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
            if (evt instanceof IdleStateEvent e && e.state() == IdleState.READER_IDLE) {
                Boolean sse = ctx.channel().attr(NettyResponseSink.SSE_MARK).get();
                if (!Boolean.TRUE.equals(sse)) {
                    log.debug("连接 {} 读空闲超 {} 秒，关闭", ctx.channel().remoteAddress(), IDLE_SECONDS);
                    ctx.close();
                }
            }
        }
    }

    /**
     * 业务处理器：入站聚合请求 → 拷出请求体 → **投虚拟线程**跑业务管线。
     *
     * <p>{@link SimpleChannelInboundHandler} 在 {@code channelRead0} 返回后自动 release 消息，
     * 故先拷贝字节再交给框架；写回由 {@link NettyResponseSink} 从虚拟线程直接发起
     * （Netty 写出线程安全，自动切回 EventLoop）。</p>
     */
    private static final class OrbitNettyHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

        private final RequestHandler requestHandler;
        private final ExecutorService businessPool;

        private OrbitNettyHandler(RequestHandler requestHandler, ExecutorService businessPool) {
            this.requestHandler = requestHandler;
            this.businessPool = businessPool;
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            NettyRawHttp raw = NettyRawHttp.of(request, ctx.channel().remoteAddress());
            String accept = request.headers().get(HttpHeaderNames.ACCEPT_ENCODING);
            if (accept != null) {
                ctx.channel().attr(TextGzipHandler.ACCEPT_ENCODING).set(accept);
            }
            boolean keepAlive = isKeepAlive(request);
            boolean head = "HEAD".equalsIgnoreCase(raw.method());
            NettyResponseSink sink = new NettyResponseSink(ctx, keepAlive, head);
            businessPool.execute(() -> {
                try {
                    requestHandler.serve(raw, sink);
                } catch (Exception ex) {
                    log.warn("业务管线未捕获异常：{}", ex.getMessage(), ex);
                    sink.fail(ex);
                }
            });
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.debug("连接异常关闭：{}", String.valueOf(cause.getMessage()));
            ctx.close();
        }

        private static boolean isKeepAlive(FullHttpRequest request) {
            String connection = request.headers().get(HttpHeaderNames.CONNECTION, "");
            String lower = connection.toLowerCase(Locale.ROOT);
            if (lower.contains("close")) {
                return false;
            }
            if (lower.contains("keep-alive")) {
                return true;
            }
            return request.protocolVersion().isKeepAliveDefault();
        }
    }

    /** Netty {@code FullHttpRequest} 的读入面实现（字段在构造时定死，记录形态）。 */
    private record NettyRawHttp(String method, String path, String query,
                                Map<String, String> headers, String remoteAddress,
                                byte[] body) implements RawHttp {

        /** 从聚合请求拷出全部要素（含请求体字节——拷出后框架即 release）。 */
        static NettyRawHttp of(FullHttpRequest request, SocketAddress remote) {
            Map<String, String> headers = new LinkedHashMap<>();
            for (Map.Entry<String, String> header : request.headers()) {
                headers.put(header.getKey().toLowerCase(Locale.ROOT), header.getValue());
            }
            byte[] body;
            try {
                body = ByteBufUtil.getBytes(request.content());
            } catch (Exception ex) {
                throw new IllegalStateException("读取请求体失败", ex);
            }
            return new NettyRawHttp(request.method().name(), request.uri().split("\\?", 2)[0],
                    queryOf(request.uri()), headers,
                    remote == null ? null : remote.toString(), body);
        }

        private static String queryOf(String uri) {
            int at = uri.indexOf('?');
            return at < 0 ? null : uri.substring(at + 1);
        }
    }
}
