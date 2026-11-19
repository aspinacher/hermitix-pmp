package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.concurrent.Promise;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 上游 HTTP 客户端：**按请求建连**，不池化。
 *
 * <p>为什么不池化：池化要处理上游宕机探活、半关连接回收、并发上限，一期用不上；
 * 挡板的量级（联调/压测辅助）按请求建连足够，且失败路径简单可控。
 *
 * <p>线程模型：connect 与 IO 都跑在**调用方传入的 EventLoopGroup** 上
 * （复用挡板自己的 worker 组，不另起一组线程）。结果经 {@link Promise} 回调给调用方，
 * 调用方通常在业务线程等它 {@code await}。
 */
public final class UpstreamClient {

    private UpstreamClient() {
    }

    /**
     * SslContext 缓存（M07）：按信任文件路径缓存——SslContext 是重量级对象
     * （含信任库解析），按请求建连的模型下不缓存会每次都重建。
     * null 键 = JVM 默认信任（系统 CA）；值给 {@code trustFile}（PEM）的用自定义信任。
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, io.netty.handler.ssl.SslContext> SSL_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static io.netty.handler.ssl.SslContext sslContext(String trustFile) throws Exception {
        String key = trustFile != null ? trustFile : "<jvm-default>";
        return SSL_CACHE.computeIfAbsent(key, k -> {
            try {
                io.netty.handler.ssl.SslContextBuilder b = io.netty.handler.ssl.SslContextBuilder.forClient();
                if (trustFile != null) {
                    b.trustManager(new java.io.File(trustFile));   // PEM 证书（自签/内网 CA）
                }
                // JDK provider（零额外依赖，离线可用）；应用默认 JDK 信任库或指定 PEM
                return b.build();
            } catch (Exception e) {
                throw new IllegalStateException("构建上游 TLS 上下文失败（trustFile=" + trustFile + "）: " + e, e);
            }
        });
    }

    /**
     * 转发结果。
     *
     * <p>头用**多值** Map：HTTP 允许多个同名头（Set-Cookie 最常见的多值头、
     * 请求侧 Cookie/Accept 亦然），单值 Map 会静默丢数据——对"完整记录报文"的工具是缺陷。
     */
    public record Result(boolean ok, int status, Map<String, List<String>> headers,
                         byte[] body, String error) {
        static Result failed(String error) {
            return new Result(false, 0, Map.of(), new byte[0], error);
        }
    }

    /**
     * 转发一个请求到上游，阻塞至响应收全或失败。
     *
     * @param group     复用的事件循环组（worker）
     * @param upstream  上游定义（含超时）
     * @param method    客户端原始 method
     * @param target    绝对 URI（由 {@code upstream.target(pathAndQuery)} 生成）
     * @param headers   客户端请求头（多值，原样透传）
     * @param body      客户端请求体
     */
    public static Result forward(EventLoopGroup group, Upstream upstream, String method,
                                 String target, Map<String, List<String>> headers, byte[] body) {
        URI uri;
        try {
            uri = URI.create(target);
        } catch (IllegalArgumentException e) {
            return Result.failed("上游地址非法: " + target);
        }

        Promise<Result> promise = group.next().newPromise();
        try {
            Bootstrap bootstrap = new Bootstrap()
                .group(group)
                .channel(io.netty.channel.socket.nio.NioSocketChannel.class)
                // 连接超时：到点连不上即 connect 失败（走 promise 失败路径）
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS,
                    upstream.connectTimeoutMs())
                .handler(new ChannelInitializer<Channel>() {
                    @Override
                    protected void initChannel(Channel ch) {
                        // M07：上游 TLS——scheme=https 时在最外层加 SslHandler
                        // （挡板↔上游之间加密；客户端↔挡板仍为明文 HTTP，CONNECT 隧道不支持见 P-3）
                        if ("https".equalsIgnoreCase(uri.getScheme())) {
                            try {
                                io.netty.handler.ssl.SslContext ssl = sslContext(upstream.trustFile());
                                ch.pipeline().addFirst("tls",
                                    ssl.newHandler(ch.alloc(), uri.getHost(), uri.getPort()));
                            } catch (Exception e) {
                                throw new IllegalStateException("TLS 初始化失败: " + e, e);
                            }
                        }
                        ch.pipeline().addLast("codec", new HttpClientCodec());
                        ch.pipeline().addLast("aggregator",
                            new HttpObjectAggregator(upstream.maxBodyLength()));
                        ch.pipeline().addLast("read-timeout",
                            new io.netty.handler.timeout.ReadTimeoutHandler(
                                upstream.readTimeoutMs(), TimeUnit.MILLISECONDS) {
                                @Override
                                protected void readTimedOut(io.netty.channel.ChannelHandlerContext c) {
                                    fail(promise, "读上游响应超时（>" + upstream.readTimeoutMs() + "ms）");
                                    c.close();
                                }
                            });
                        ch.pipeline().addLast("read", new SimpleChannelInboundHandler<FullHttpResponse>() {
                            @Override
                            protected void channelRead0(ChannelHandlerContext ctx, FullHttpResponse resp) {
                                if (promise.isDone()) {
                                    return;
                                }
                                promise.setSuccess(toResult(resp));
                                ctx.close();
                            }
                        });
                        ch.pipeline().addLast("err", new ChannelInboundHandlerAdapter() {
                            @Override
                            public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                                // **必须关闭**：另两条终止路径（readTimedOut / channelRead0）都关了；
                                // 这里只 fail 不关会让出站 Channel 悬着（上游解码错、响应中途重置等）
                                // → 反复出错时 FD 持续累积。出站是共享 worker 组，泄漏会拖垮整个进程。
                                fail(promise, "上游 IO 异常: " + cause);
                                ctx.close();
                            }
                        });
                    }
                });

            bootstrap.connect(uri.getHost(), uri.getPort()).addListener((ChannelFutureListener) f -> {
                if (!f.isSuccess()) {
                    fail(promise, "连接上游失败: " + f.cause());
                    return;
                }
                Channel ch = f.channel();
                // 建连后若已超时/已失败，别白发请求
                if (promise.isDone()) {
                    ch.close();
                    return;
                }
                ch.writeAndFlush(buildRequest(method, uri, headers, body))
                    .addListener((ChannelFutureListener) w -> {
                        if (!w.isSuccess()) {
                            // **必须关**：写失败（对端已断开/管道错）时连接仍开着，
                            // 与 readTimedOut / channelRead0 / exceptionCaught 三条终止路径口径一致。
                            // 漏关则出站 Channel 悬着——出站复用共享 worker 组，FD 持续累积会拖垮进程。
                            fail(promise, "写上游请求失败: " + w.cause());
                            w.channel().close();
                        }
                    });
            });
        } catch (Exception e) {
            return Result.failed("转发初始化失败: " + e);
        }

        try {
            // await 只表示"等到了（成功或失败）"，结果从 promise 上取
            promise.await(upstream.readTimeoutMs() + upstream.connectTimeoutMs() + 1000,
                TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed("等待上游响应被中断");
        }
        if (promise.isSuccess()) {
            return promise.getNow();
        }
        Throwable cause = promise.cause();
        return Result.failed(cause != null ? cause.toString() : "上游响应未完成");
    }

    /** 只给 promise 记一个失败原因（幂等）：promise 已结束时不再写，
     *  免得“迟到的失败”覆盖已成功的（promise 没有 trySuccess，重复 set 会抛）。 */
    private static void fail(Promise<Result> promise, String reason) {
        if (!promise.isDone()) {
            promise.tryFailure(new java.util.concurrent.TimeoutException(reason));
        }
    }

    private static DefaultFullHttpRequest buildRequest(String method, URI uri,
                                                       Map<String, List<String>> headers, byte[] body) {
        HttpMethod m;
        try {
            m = HttpMethod.valueOf(method.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            m = HttpMethod.GET;
        }
        DefaultFullHttpRequest req = new DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, m, uri.getRawPath() + queryOf(uri),
            Unpooled.wrappedBuffer(body != null ? body : new byte[0]));
        if (headers != null) {
            headers.forEach((k, values) -> {
                // Host 由 Netty 依据 URI 生成；逐字透传会与目标主机不符
                if (k.equalsIgnoreCase("Host") || values == null) {
                    return;
                }
                // **hop-by-hop 头不透传**（RFC 7230 §6.1：代理必须消费而非转发）：
                // Connection/Keep-Alive/TE/Trailer/Transfer-Encoding/Upgrade 是逐跳语义，
                // 转发到上游无意义甚至有害；Proxy-Authorization/Proxy-Authenticate 更会把
                // **本代理的凭证泄漏给上游**（安全）。逐跳头由本代理自行处理。
                if (isHopByHop(k)) {
                    return;
                }
                // **逐个 add 而非 set**：同名多值头（Cookie/Accept 等）必须全带上，set 会只剩最后一个
                for (String v : values) {
                    req.headers().add(k, v);
                }
            });
        }
        req.headers().set(HttpHeaderNames.HOST, uri.getHost() + ":" + uri.getPort());
        req.headers().set(HttpHeaderNames.CONTENT_LENGTH, req.content().readableBytes());
        return req;
    }

    /** 逐跳（hop-by-hop）头：RFC 7230 §6.1 规定代理**必须消费而非转发**。
     *  转发到上游无意义或有害；Proxy-Authorization/Authenticate 更会泄漏本代理凭证。 */
    private static boolean isHopByHop(String name) {
        return switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade",
                 "proxy-authenticate", "proxy-authorization" -> true;
            default -> false;
        };
    }

    private static String queryOf(URI uri) {        return uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "";
    }

    private static Result toResult(FullHttpResponse resp) {
        io.netty.buffer.ByteBuf content = resp.content();
        byte[] body = new byte[content.readableBytes()];
        content.readBytes(body);
        Map<String, List<String>> headers = new java.util.LinkedHashMap<>();
        resp.headers().forEach(e ->
            headers.computeIfAbsent(e.getKey(), k -> new java.util.ArrayList<>()).add(e.getValue()));
        return new Result(true, resp.status().code(), headers, body, null);
    }
}
