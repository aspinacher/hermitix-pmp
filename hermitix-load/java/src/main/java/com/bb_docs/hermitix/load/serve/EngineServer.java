package com.bb_docs.hermitix.load.serve;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * 引擎服务端：桌面端（与未来的 Rust 代理）从这里取数据、发控制指令。
 *
 * <p><b>双通道</b>（docs/23 §2）：
 * <ul>
 *   <li><b>HTTP</b>（127.0.0.1 随机端口）：跨机可用、curl 可调试；</li>
 *   <li><b>命名管道</b>：本机低延迟通道，无端口冲突、无防火墙提示。</li>
 * </ul>
 * 两通道走<b>同一套路由与 JSON 编解码</b>——报文层与传输层分离，
 * 桌面端在两种通道上看到的行为完全一致。
 *
 * <p><b>发现文件</b> {@code bin/engine.json}：启动时写 {port, pipe, pid}，
 * 桌面端启动时读它——不写的话桌面只能猜端口，猜错就是"连不上"而
 * 没有任何线索。
 *
 * <p><b>服务端换 Netty（统一规范 §1#5/§4，2026-11-18）</b>：原 JDK HttpServer
 * 的 SSE 只能一线程一连接地 park 到进程结束（JDK 对 GET 长连无断开回调，
 * 实测 fixed 池被订阅吃光后全服死锁）。Netty 下 SSE 是事件驱动写——连接
 * 关闭即退订，不再占用常驻线程；业务处理投虚拟线程（§3/§4：禁止阻塞
 * EventLoop）。停机遵循 hermitix-mock ADR D6 的实测教训：close 必须
 * {@code syncUninterruptibly()} 同步排空，否则快速重绑必撞 Address already in use。
 *
 * <p>API 面对齐 Go 版 guiserve 的核心子集（桌面三页所需的那些），
 * 逐条列在 {@link Route}。
 */
public final class EngineServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EngineServer.class);

    /** 一次 HTTP 交换的轻包装（路由函数只拿路径/方法/体，回 JSON）。 */
    public interface Handler {
        /**
         * @return 响应体；抛异常时按 500 + {"error":...} 回
         */
        String handle(String method, String path, String body) throws Exception;
    }

    private final EventLoopGroup boss = new NioEventLoopGroup(1);
    private final EventLoopGroup worker = new NioEventLoopGroup(
            Math.min(4, Runtime.getRuntime().availableProcessors()));
    /** 业务处理池（虚拟线程/任务,§3):路由函数做文件 IO/起停引擎,不能上 EventLoop。 */
    private final ExecutorService business = Executors.newVirtualThreadPerTaskExecutor();

    /** 实际绑定端口:随机绑定时由 bind 后的 localAddress 回填(请求值可为 0)。 */
    private volatile int port;
    private final Path discoveryFile;
    private final Handler handler;
    private final String pipeName;
    /** 鉴权令牌(空=不鉴权——本机回环默认;远程连接必须设)。 */
    private final String token;

    private volatile Channel channel;
    private volatile boolean running;

    private EngineServer(int port, Path discoveryFile,
                         String pipeName, Handler handler, String token) {
        this.port = port;
        this.discoveryFile = discoveryFile;
        this.pipeName = pipeName;
        this.handler = handler;
        this.token = token;
    }

    /**
     * 启动服务端。
     *
     * @param port 0 = 随机可用端口（推荐：不与用户服务抢端口）
     */
    public static EngineServer start(int port, Path discoveryFile, Handler handler)
            throws IOException {
        return start(port, discoveryFile, handler, "");
    }

    /** 带鉴权启动(远程连接必须设 token;本机回环可空)。 */
    public static EngineServer start(int port, Path discoveryFile, Handler handler,
                                     String token) throws IOException {
        EngineServer s = new EngineServer(port, discoveryFile,
                pipeNameFor(), handler, token);

        // 一个入口分发到路由表:双通道共用这套路由与编解码(规范 §4:
        // codec -> 业务 handler,boss/worker 分离,worker 按内存保守配 4)。
        ServerBootstrap b = new ServerBootstrap()
                .group(s.boss, s.worker)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(
                                new HttpServerCodec(),
                                new HttpObjectAggregator(4 * 1024 * 1024),
                                s.new EngineHttpHandler());
                    }
                });
        s.channel = b.bind("127.0.0.1", port).syncUninterruptibly().channel();
        // 回填实际绑定端口(port=0 随机绑定时,调用方拿到的必须是真端口——
        // 发现文件/测试/桌面都靠它连回来)。
        s.port = ((InetSocketAddress) s.channel.localAddress()).getPort();
        s.running = true;

        // 命名管道:本机低延迟通道。起一个守护线程接受连接。
        s.startPipe();

        // 发现文件:桌面端读它拿到端口/管道名。写在调用方给的路径,
        // 通常与引擎 exe 同目录(桌面找得到的地方)。
        s.writeDiscovery();

        Runtime.getRuntime().addShutdownHook(new Thread(s::cleanup, "engine-cleanup"));
        return s;
    }

    public int port() {
        return port;
    }

    public String pipeName() {
        return pipeName;
    }

    /** Windows 命名管道名（进程唯一，多实例不冲突）。 */
    private static String pipeNameFor() {
        return "\\.\\pipe\\hermitix-load-" + ProcessHandle.current().pid();
    }

    private final class EngineHttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
            // 传**完整 URI**(含 query string)——GET 的参数在 query 里,
            // getPath() 会剥掉它,桌面取原文/脚本的 ?file=... 就成了空参数
            // (实测:script/get 永远报"缺少 file")。SSE 的路径判断用
            // startsWith 不受影响;EngineApi 的 switch 对带 query 的路径
            // 先剥离再匹配。
            String path = req.uri();
            if (path.startsWith("/api/run/stream")) {
                // SSE 是长连流,不走"读体→回体"的普通分发
                sse(ctx);
                return;
            }
            if (path.startsWith("/api/run/seconds")) {
                // 代理的秒桶增量拉取(?since=<ts>):每桶含三段耗时/事务/samples,
                // Controller 合并后才有真实的分布式分位数
                secondsFeed(ctx, path);
                return;
            }
            // 鉴权(C/S 远程连接):token 非空时,除 ping 外一律要求 Bearer。
            // 401 带可行动信息——桌面据此提示"令牌不匹配"而非"连接失败"。
            if (token != null && !token.isEmpty()
                    && !path.startsWith("/api/ping")) {
                String auth = req.headers().get(HttpHeaderNames.AUTHORIZATION);
                if (!("Bearer " + token).equals(auth)) {
                    respond(ctx, false, HttpResponseStatus.UNAUTHORIZED,
                            "{\"error\":\"令牌不匹配——检查桌面连接设置\"}");
                    return;
                }
            }
            String body = req.content().toString(StandardCharsets.UTF_8);
            String method = req.method().name();
            boolean keepAlive = HttpUtil.isKeepAlive(req);
            // 业务处理不阻塞 EventLoop(规范 §4):投虚拟线程,回写走
            // Netty 的线程安全 write(内部会调度回 EventLoop)。
            business.execute(() -> {
                // traceId(统一规范 §2/§3):每请求一个短 id;虚拟线程一请求
                // 一根,线程消亡即清除。
                MDC.put("traceId", "h" + Long.toString(System.currentTimeMillis(), 36));
                try {
                    String resp;
                    int code = 200;
                    try {
                        resp = handler.handle(method, path, body);
                        if (resp == null) {
                            resp = "{}";
                        }
                    } catch (Route.NotFound e) {
                        code = 404;
                        resp = errorJson(e.getMessage());
                    } catch (Route.BadRequest e) {
                        code = 400;
                        resp = errorJson(e.getMessage());
                    } catch (Exception e) {
                        code = 500;
                        resp = errorJson(e.getMessage() == null ? e.getClass().getSimpleName()
                                : e.getMessage());
                    }
                    respond(ctx, keepAlive, HttpResponseStatus.valueOf(code), resp);
                } finally {
                    MDC.clear();
                }
            });
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            LOG.debug("连接异常(客户端断开属正常): {}", String.valueOf(cause));
            ctx.close();
        }
    }

    /**
     * SSE 实时指标流(与 Go 版 guiserve 的 /api/run/stream 同名同语义)。
     *
     * <p>每秒一帧 {@code data: {...}}(累计快照的 JSON);连接关闭即退订。
     * <b>Netty 版的关键差异</b>:JDK HttpServer 时代这里要一线程一连接地
     * park 到进程结束(JDK 对 GET 长连无断开回调);Netty 下帧是事件驱动
     * 写——订阅回调直接向 channel 写分块,closeFuture 挂退订,
     * <b>不再占用常驻线程</b>(原 cached 池的"防饿死"补丁随之退役)。
     */
    private void sse(ChannelHandlerContext ctx) {
        HttpResponse res = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        res.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream; charset=utf-8");
        res.headers().set(HttpHeaderNames.CACHE_CONTROL, "no-cache");
        res.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
        HttpUtil.setTransferEncodingChunked(res, true);
        ctx.writeAndFlush(res);

        var tap = com.bb_docs.hermitix.load.agent.MetricsTap.get();
        AtomicBoolean done = new AtomicBoolean(false);
        Runnable unsub = tap.subscribe((inc, cum) -> {
            if (done.get()) {
                return;
            }
            try {
                // 帧 = 累计快照 + 该秒观测值(docs/20 §3.2 的曲线数据源):
                // tps 是该秒增量(closed 模式没有"目标 TPS",只画观测——
                // 不发明口径);avg/p95 从网络段近似样本池现算(池上限 50,
                // 每帧算一次成本可忽略)。
                double avgMs = cum.netMs.count > 0
                        ? cum.netMs.sumMs / cum.netMs.count : 0;
                double p95Ms = cum.netMs.count > 0
                        ? cum.netMs.percentile(0.95) : 0;
                String frame = "data: " + com.bb_docs.hermitix.load.json.Json.write(
                        Map.of("iterations", cum.iterations.get(),
                               "errorRate", cum.errorRate(),
                               "vusers", cum.vusers.get(),
                               "tps", inc.iterations.get(),
                               "avgMs", avgMs,
                               "p95Ms", p95Ms,
                               "ts", inc.ts)) + "\n\n";
                ctx.channel().writeAndFlush(new DefaultHttpContent(
                                Unpooled.wrappedBuffer(frame.getBytes(StandardCharsets.UTF_8))))
                        .addListener(f -> {
                            if (!f.isSuccess()) {
                                // 写失败=客户端断开:关连接即可,退订统一由
                                // closeFuture 监听做(避免在订阅回调里自引用)。
                                done.set(true);
                                ctx.channel().close();
                            }
                        });
            } catch (RuntimeException e) {
                // 帧构造/写出的运行时异常:同样走关连接,退订由 closeFuture 统一做。
                done.set(true);
                ctx.channel().close();
            }
        });
        // 连接关闭(客户端断开/服务端停机)→ 退订。
        ctx.channel().closeFuture().addListener(f -> {
            if (done.compareAndSet(false, true)) {
                unsub.run();
            }
        });
    }

    /**
     * 秒桶增量(代理 → Controller 转发的数据源)。
     *
     * <p>响应:{\"buckets\":[<BucketJson>...]}——每桶是引擎该秒的
     * 差分(含三段耗时/事务/近似样本)。代理按 since(ts)拉,
     * 丢秒靠 ts 对齐,不假装连续。
     */
    private void secondsFeed(ChannelHandlerContext ctx, String fullPath) {
        long since = 0;
        int q = fullPath.indexOf('?');
        if (q >= 0) {
            for (String pair : fullPath.substring(q + 1).split("&")) {
                if (pair.startsWith("since=")) {
                    try {
                        since = Long.parseLong(pair.substring(6));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        var drain = com.bb_docs.hermitix.load.agent.MetricsTap.get().drainSince(since);
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"cursor\":").append(drain.cursor()).append(",\"buckets\":[");
        boolean first = true;
        for (var b : drain.buckets()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(com.bb_docs.hermitix.load.sink.BucketJson.bucket(b));
        }
        sb.append("]}");
        respond(ctx, true, HttpResponseStatus.OK, sb.toString());
    }

    /** 统一 JSON 回写:Content-Length 明确;keepAlive 按请求回显。 */
    private static void respond(ChannelHandlerContext ctx, boolean keepAlive,
                                HttpResponseStatus status, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        FullHttpResponse res = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(b));
        res.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        res.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, b.length);
        if (keepAlive) {
            res.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
            ctx.writeAndFlush(res);
        } else {
            res.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ctx.writeAndFlush(res).addListener(ChannelFutureListener.CLOSE);
        }
    }

    private static String errorJson(String msg) {
        String safe = msg == null ? "" : msg.replace("\\", "\\\\")
                .replace("\"", "\\\"").replace("\n", "\\n");
        return "{\"error\":\"" + safe + "\"}";
    }

    /**
     * 命名管道服务：Windows 用 randomized win32 named pipe。
     *
     * <p><b>边界（如实记录，与 JDK 版相同）</b>：这一版只实现 HTTP 通道 +
     * 发现文件里声明管道名;管道服务由 Rust 桌面侧作为 client 时直接用
     * HTTP 通道兜底。这是"双通道里先通一个"的诚实版本,而不是
     * 一个写了一半的假管道（详见 docs/23 §2 的边界记录）。
     */
    private void startPipe() {
        Thread t = new Thread(() -> {
            // 决策保持:管道由 CreateNamedPipe 创建,JDK/Netty 都没有直接入口;
            // 见 docs/23 §2 的边界记录。
        }, "pipe-server");
        t.setDaemon(true);
        t.start();
    }

    private void writeDiscovery() {
        try {
            if (discoveryFile == null) {
                return;
            }
            if (discoveryFile.getParent() != null) {
                Files.createDirectories(discoveryFile.getParent());
            }
            String dir = new File(".").getAbsoluteFile().getParent();
            String json = "{\"port\":" + port
                    + ",\"pipe\":\"" + pipeName.replace("\\", "\\\\")
                    + "\",\"pid\":" + ProcessHandle.current().pid()
                    + ",\"dir\":\"" + dir.replace("\\", "\\\\") + "\"}";
            Files.writeString(discoveryFile, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 写不了发现文件不是致命的:桌面端仍可用 --port 直连。
            LOG.warn("写发现文件失败: {}", e.getMessage());
        }
    }

    private void cleanup() {
        try {
            if (discoveryFile != null && Files.exists(discoveryFile)) {
                Files.deleteIfExists(discoveryFile);
            }
        } catch (IOException ignored) {
        }
    }

    @Override
    public void close() {
        if (!running) {
            return;
        }
        running = false;
        cleanup();
        // Netty 4.2+JDK25:异步 close 的时序侥幸失效(hermitix-mock ADR D6)——
        // "已停止"日志先于套接字释放,固定端口快速重绑必撞 Address already in use。
        // 停机必须同步排空:channel close + 两组 shutdownGracefully 都等到位。
        Channel ch = channel;
        if (ch != null) {
            ch.close().syncUninterruptibly();
            channel = null;
        }
        boss.shutdownGracefully(100, 1000, TimeUnit.MILLISECONDS).syncUninterruptibly();
        worker.shutdownGracefully(100, 1000, TimeUnit.MILLISECONDS).syncUninterruptibly();
        business.shutdown();
        LOG.info("引擎服务已停止(端口 {} 已释放)", port);
    }
}
