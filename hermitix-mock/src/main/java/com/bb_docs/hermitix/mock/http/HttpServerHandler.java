package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.ChannelUtil;
import com.bb_docs.hermitix.mock.server.base.FaultSpec;
import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.WsSessionRegistry;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory;
import io.netty.util.AttributeKey;
import io.netty.util.CharsetUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * HTTP 请求处理器（异步执行模型）
 *
 * <p>事件线程只做：路由匹配 → 构建请求上下文 → 提交脚本执行器。
 * Groovy 脚本在业务线程池执行（真实交易响应时间长短不一，同步执行会占满
 * worker 事件线程拖垮编解码），完成后经回调在业务线程写回响应。
 *
 * <p>写回依赖 Netty writeAndFlush 的线程安全性（可跨线程调用）。
 */
public class HttpServerHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
    private static final Logger log = LoggerFactory.getLogger(HttpServerHandler.class);

    private final HttpGroovyScriptEngine scriptEngine;
    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级，按 (组, 交易) 记数）。 */
    private final Metrics metrics;

    /** 全局响应延时（模拟慢下游 / 类 LoadRunner pacing）：基准 + 均匀抖动。0 = 不延时。
     *  交易级声明式 {@code delayMs}（>0）优先于此。见《05-声明式交易》§3.4 / 《04-高 TPS 与性能》。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    /** 当前请求的埋点上下文（挂在 channel 上）：起始纳秒 + 路由命中的 (组, 交易)。
     *  既是**重复回包守卫**（谁先取走谁负责回），也供**异常/断连**路径补记一次结束。
     *  注：HTTP/1.1 管道化时同 channel 多请求会共用该属性——本项目客户端不做管道化，可接受。 */
    private static final AttributeKey<ReqCtx> REQ_CTX = AttributeKey.valueOf("hermitix.reqCtx");

    /** 一次请求的埋点：起始纳秒 + 路由命中的交易（未命中时为空串）。 */
    private static final class ReqCtx {
        final long t0;
        volatile String group = "";
        volatile String tx = "";

        ReqCtx(long t0) {
            this.t0 = t0;
        }
    }

    public HttpServerHandler(HttpGroovyScriptEngine scriptEngine, ScriptExecutor scriptExecutor,
                            Metrics metrics) {
        this(scriptEngine, scriptExecutor, metrics, 0, 0);
    }

    public HttpServerHandler(HttpGroovyScriptEngine scriptEngine, ScriptExecutor scriptExecutor,
                            Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        this.scriptEngine = scriptEngine;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = Math.max(0, responseDelayMs);
        this.responseDelayJitterMs = Math.max(0, responseDelayJitterMs);
    }

    /** 本次请求的**全局**延时（ms）：基准 + 均匀抖动（[0, jitter]）；两者皆 0 → 0（不延时）。
     *  类 LoadRunner pacing：jitter=0 为「固定」，jitter>0 为「随机区间」[base, base+jitter]。 */
    private long globalDelayMs() {
        if (responseDelayMs <= 0 && responseDelayJitterMs <= 0) {
            return 0;
        }
        long jitter = responseDelayJitterMs > 0
            ? java.util.concurrent.ThreadLocalRandom.current().nextLong(responseDelayJitterMs + 1L) : 0;
        return responseDelayMs + jitter;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        ReqCtx rc = new ReqCtx(metrics.begin());   // 埋点：一次请求的开始（所有回包路径都会 end）
        ctx.channel().attr(REQ_CTX).set(rc);
        String uri = request.uri();
        String method = request.method().name();

        // 解析查询参数（分离出路径与 ?key=value 参数表）。
        // **快路径**只对"既无 '?' 也无 percent/plus 编码"的 uri 生效——这种请求直接切字符串，
        // 不建 QueryStringDecoder（那家伙会自建 parameters 表、处理 fragment/charset）。
        // ⚠ 不能一见"无 ?"就裸切：QueryStringDecoder.path() 会做 percent 解码，
        //   裸切会让 `/api/users/a%20b` 的路由参数从 "a b" 变回 "a%20b"（静默改变路由结果）。
        //   该语义由 HttpRoutingFunctionalTest#percentEncodedPathIsDecoded 看守。
        int q = uri.indexOf('?');
        String path;
        Map<String, List<String>> queryParams;
        if (q < 0 && !needsUriDecode(uri)) {
            path = uri;
            queryParams = java.util.Collections.emptyMap();
        } else {
            QueryStringDecoder decoder = new QueryStringDecoder(uri);
            path = decoder.path();
            queryParams = decoder.parameters();
        }

        // M08 跨进程事件总线：/__ws/broadcast/{组} —— JOB（脚本 stdlib POST）或 curl
        // 把消息推给「该交易组建立的 WS 客户端」。内部端点，早于交易匹配（不进路由表）。
        if (path.startsWith("/__ws/broadcast/")) {
            handleWsBroadcast(ctx, request, path);
            return;
        }

        // M14 SSE 广播端点：/__sse/broadcast/{组} —— 与 WS 对称的跨进程推
        if (path.startsWith("/__sse/broadcast/")) {
            handleSseBroadcast(ctx, request, path);
            return;
        }

        // 根据路径与方法匹配交易脚本
        MatchResult matchResult = scriptEngine.matchTransaction(path, method);

        if (matchResult == null) {
            // 未注册路由：返回 404
            sendJson(ctx, request, HttpResponseStatus.NOT_FOUND,
                Map.of("error", "未找到匹配的交易: " + method + " " + path));
            return;
        }
        // 记录命中的接口（组, 交易），供回包时按接口记数
        rc.group = matchResult.transaction().getGroup();
        rc.tx = matchResult.transaction().getName();

        // 构建请求上下文（事件线程内完成——request.content 之后不再被读取）
        HttpRequestContext requestContext = buildRequestContext(
            path, request.method(), request, queryParams, ctx, matchResult.pathParams());

        // M14 SSE 交易：GET 该 path → 挂起长连接（text/event-stream），推送经组级注册表
        if (matchResult.transaction() instanceof HttpGroovyScriptEngine.HttpTransaction htSse
                && htSse.isSse()) {
            handleSse(ctx, request, htSse, rc);
            return;
        }

        // M08 WebSocket 交易：Upgrade 请求 → 握手并挂逐消息处理器（普通 GET 回 426 提示）
        if (matchResult.transaction() instanceof HttpGroovyScriptEngine.HttpTransaction ht0
                && ht0.isWebSocket()) {
            if (!request.headers().contains(HttpHeaderNames.UPGRADE)) {
                sendJson(ctx, request, HttpResponseStatus.UPGRADE_REQUIRED,
                    Map.of("error", "该交易为 WebSocket 交易，请以 WS 升级方式连接",
                        "path", path));
                return;
            }
            String wsHost = request.headers().get(HttpHeaderNames.HOST, "localhost");
            WebSocketServerHandshakerFactory factory =
                new WebSocketServerHandshakerFactory("ws://" + wsHost + request.uri(), null, false, 1024 * 1024);
            WebSocketServerHandshaker handshaker = factory.newHandshaker(request);
            if (handshaker == null) {
                WebSocketServerHandshakerFactory.sendUnsupportedVersionResponse(ctx.channel());
                return;
            }
            metrics.end(rc.t0, rc.group, rc.tx, false);   // 升级本身记一次指标（会话建立观测点）
            String wsClientIp = String.valueOf(ctx.channel().remoteAddress());
            var wsRegistry = ht0.groupOrNull() != null ? ht0.groupOrNull().wsSessions() : null;
            String prePipeline = String.join(",", ctx.channel().pipeline().names());
            handshaker.handshake(ctx.channel(), request).addListener(f -> {
                if (f.isSuccess()) {
                    log.info("WS 会话建立: {}/{}（{}）", rc.group, rc.tx, request.uri());
                    if (wsRegistry != null) {
                        wsRegistry.register(ctx.channel());   // M08 主动推送：注册进组（Channel 为 key）
                    }
                    ctx.pipeline().addLast(new WsTradingHandler(ht0, scriptExecutor, metrics,
                        request.uri(), queryParams, request.headers(), wsClientIp, wsRegistry));
                } else {
                    log.warn("WS 握手失败: {} — {}（握手前 pipeline: {}）", request.uri(), f.cause(), prePipeline);
                    // 握手失败要让客户端知道（否则挂到超时）；原因写回便于诊断
                    sendJson(ctx, request, HttpResponseStatus.INTERNAL_SERVER_ERROR,
                        Map.of("error", "WS 握手失败", "reason", String.valueOf(f.cause()),
                            "prePipeline", prePipeline));
                }
            });
            return;
        }

        // M05 故障注入：命中（确定性每 N 次 1 次）则**跳过脚本/声明式**，直接回故障响应——
        // fault.http 与 response: 节同构，复用同一条渲染/写回路径（《05》§3 S1~S4 全量可用）
        FaultSpec fault = matchResult.transaction().getFaultSpec();
        if (fault != null && fault.shouldFire() && fault.httpCfg() != null) {
            metrics.recordFault(rc.group, rc.tx);
            log.info("故障注入[http]: {}/{} → status={}", rc.group, rc.tx, fault.httpCfg().get("status"));
            sendRendered(ctx, request,
                FixedResponse.fromConfig(fault.httpCfg()).render(requestContext));
            return;
        }

        // 声明式（S1+S2）：固定响应**不跑脚本**——命中即用请求上下文**请求时渲染**写回
        // （请求路径里没有解释器，见《05-声明式交易》§1；`${...}` 取值见 §3.2）。
        if (matchResult.transaction() instanceof HttpGroovyScriptEngine.HttpTransaction ht
                && ht.getFixedResponse() != null) {
            sendRendered(ctx, request, ht.getFixedResponse().render(requestContext));
            return;
        }

        HttpResponseContext responseContext = new HttpResponseContext();
        String description = method + " " + path;

        long globalDelay = globalDelayMs();
        try {
            // 异步执行脚本；完成/超时/异常经回调写回
            scriptExecutor.submit(matchResult.transaction(), requestContext, responseContext,
                description,
                response -> {
                    Runnable send = () -> sendResponse(ctx, request, ((HttpResponseContext) response).getStatus(),
                        ((HttpResponseContext) response).getResponseBytes(),
                        response.getHeaders().get("Content-Type"),
                        response.getHeaders());
                    // 全局延时（pacing）：同声明式——调度到事件循环，不吃业务线程
                    if (globalDelay > 0) {
                        ctx.executor().schedule(send, globalDelay, TimeUnit.MILLISECONDS);
                    } else {
                        send.run();
                    }
                },
                reason -> sendJson(ctx, request, HttpResponseStatus.INTERNAL_SERVER_ERROR,
                    Map.of("error", "交易执行失败", "reason", reason == null ? "" : reason)));
        } catch (RejectedExecutionException e) {
            // 业务池队列满：立即回 503，不占事件线程等待
            log.warn("脚本执行队列已满，回 503: {} {}", method, path);
            sendJson(ctx, request, HttpResponseStatus.SERVICE_UNAVAILABLE,
                Map.of("error", "服务繁忙", "hint", "挡板脚本执行队列已满，请稍后重试"));
        }
    }

    /**
     * 渲染结果写回（声明式与故障注入共用）：交易级 {@code delayMs}（《05》§3.4）优先，未设时用
     * **全局延时**（pacing）。两者都**不在事件线程上 sleep**——调度到事件循环、延时后再写回
     * （故延时不吃业务线程、不拖吞吐；见《04》性能）。
     */
    private void sendRendered(ChannelHandlerContext ctx, FullHttpRequest request,
                              FixedResponse.Rendered r) {
        Runnable send = () -> sendResponse(ctx, request, HttpResponseStatus.valueOf(r.status()),
            r.body(), r.contentType(), r.headers());
        long delay = r.delayMs() > 0 ? r.delayMs() : globalDelayMs();
        if (delay > 0) {
            ctx.executor().schedule(send, delay, TimeUnit.MILLISECONDS);
        } else {
            send.run();
        }
    }

    /**
     * M14 SSE 广播端点：`POST/GET /__sse/broadcast/{组}?text=...`（或 body 为 text）
     * —— 推给该组所有 SSE 长连接（{@code data: text} 帧）。与 WS 端点同构：内部端点无鉴权，
     * 组不存在或无连接 ⇒ {@code delivered:0} 仍回 200（「没人在听」不是发送方错误）。
     */
    private void handleSseBroadcast(ChannelHandlerContext ctx, FullHttpRequest request, String path) {
        String group = path.substring("/__sse/broadcast/".length()).trim();
        String text = request.getMethod() == HttpMethod.POST && request.content().isReadable()
            ? request.content().toString(CharsetUtil.UTF_8)
            : new QueryStringDecoder(request.uri()).parameters()
                .getOrDefault("text", java.util.List.of("")).get(0);
        int delivered = 0;
        boolean found = false;
        for (Group g : scriptEngine.allGroups()) {
            if (g.name.equals(group)) {
                found = true;
                delivered = g.sseSessions().broadcast(text);
                break;
            }
        }
        if (!found) {
            log.warn("SSE 广播目标组不存在: {}", group);
        }
        sendJson(ctx, request, HttpResponseStatus.OK,
            Map.of("group", group, "delivered", delivered, "length", text.length()));
    }

    /**
     * M14 SSE 交易：GET 该 path → 回 200 + {@code text/event-stream} 并**保持连接**
     * （不关闭）；客户端经 EventSource 持续收 {@code data: ...} 帧。
     *
     * <p>推送来源：内部端点 {@code POST /__sse/broadcast/{组}}（JOB 脚本/curl 跨进程推，
     * 与 WS 的 {@code /__ws/broadcast/{组}} 同构）；组内也可由脚本经
     * {@code request.sseBroadcast} 推（引擎在交易执行前注入，见 Transaction.invokeEntry）。
     *
     * <p>边界：单连接**只挂起不执行脚本**（SSE 是服务端推送流，不是请求-响应语义）；
     * 脚本交易声明 {@code sse: true} 时脚本不参与本连接（连接即订阅）。
     *
     * <p>wire 格式：响应**显式声明 chunked**（无 Content-Length 的长连接必选分帧），
     * 事件以 {@link DefaultHttpContent} 写出（编码器补 chunk 长度头，见 SseSessionRegistry）。
     */
    private void handleSse(ChannelHandlerContext ctx, FullHttpRequest request,
                           HttpGroovyScriptEngine.HttpTransaction tx, ReqCtx rc) {
        var group = tx.groupOrNull();
        if (group == null) {
            sendJson(ctx, request, HttpResponseStatus.INTERNAL_SERVER_ERROR,
                Map.of("error", "SSE 交易缺少组上下文"));
            return;
        }
        metrics.end(rc.t0, rc.group, rc.tx, false);   // 会话建立记一次指标
        // 埋点上下文已消费——清掉，避免连接后续异常时 exceptionCaught 重复 end（双计）
        ctx.channel().attr(REQ_CTX).set(null);
        DefaultHttpResponse resp = new DefaultHttpResponse(HttpVersion.HTTP_1_1,
            HttpResponseStatus.OK);
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream; charset=utf-8");
        resp.headers().set(HttpHeaderNames.CACHE_CONTROL, "no-cache");
        // 显式 chunked：无 Content-Length 的长连接，靠分帧界定每条事件（HTTP/1.1 keep-alive 合法）
        HttpUtil.setTransferEncodingChunked(resp, true);
        ctx.writeAndFlush(resp);
        var registry = group.sseSessions();
        registry.register(ctx.channel());
        // 断连摘除（注册表内的 Channel 为 key）
        ctx.channel().closeFuture().addListener(future -> registry.unregister(ctx.channel()));
        log.info("SSE 会话建立: {}/{}（{}）", rc.group, rc.tx, request.uri());
    }

    /**
     * M08 跨进程事件总线：`POST/GET /__ws/broadcast/{组}?text=...`（或 body 为 text）。
     *
     * <p>典型形态：**jobServer 的 JOB 脚本**定时算出一条行情 → Groovy stdlib 或 curl
     * POST 到本端点 → 消息扇出给**该交易组当前所有 WS 客户端**。这补上
     * 「JOB 与 httpServer 进程互斥 ⇒ 定时推送跨进程」当时留的缺口（同进程扇出仍走
     * 脚本 `request.wsBroadcast`）。
     *
     * <p>语义边界：**内部端点无鉴权**（同机 / 内网联调定位）；组不存在或无 WS 客户端 ⇒
     * `delivered=0` 正常回 200（不报错——「没人在听」不是发送方错误）。
     */
    private void handleWsBroadcast(ChannelHandlerContext ctx, FullHttpRequest request, String path) {
        String group = path.substring("/__ws/broadcast/".length()).trim();
        String text = request.getMethod() == HttpMethod.POST && request.content().isReadable()
            ? request.content().toString(CharsetUtil.UTF_8)
            : new QueryStringDecoder(request.uri()).parameters()
                .getOrDefault("text", java.util.List.of("")).get(0);

        int delivered = 0;
        WsSessionRegistry registry = null;
        for (Group g : scriptEngine.allGroups()) {
            if (g.name.equals(group)) {
                registry = g.wsSessions();
                break;
            }
        }
        if (registry != null) {
            delivered = registry.broadcast(text);
        } else {
            log.warn("WS 广播目标组不存在: {}", group);
        }
        sendJson(ctx, request, HttpResponseStatus.OK,
            Map.of("group", group, "delivered", delivered, "length", text.length()));
    }

    /** 便捷方法：以 JSON 发送错误响应。 */
    /** uri 里是否含需要解码的字符（`%XX` 或 `+`）——没有就可走切字符串的快路径。 */
    private static boolean needsUriDecode(String uri) {
        for (int i = 0, n = uri.length(); i < n; i++) {
            char c = uri.charAt(i);
            if (c == '%' || c == '+') {
                return true;
            }
        }
        return false;
    }

    private void sendJson(ChannelHandlerContext ctx, FullHttpRequest request,
                          HttpResponseStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = Json.MAPPER.writeValueAsString(body).getBytes(CharsetUtil.UTF_8);
        } catch (Exception e) {
            bytes = "{}".getBytes(CharsetUtil.UTF_8);
        }
        sendResponse(ctx, request, status, bytes, "application/json", null);
    }

    /** 构建脚本可用的请求上下文（含路径参数、查询参数、请求头、正文与客户端 IP）。 */
    private HttpRequestContext buildRequestContext(String path, HttpMethod method,
                                                    FullHttpRequest request,
                                                    Map<String, List<String>> queryParams,
                                                    ChannelHandlerContext ctx,
                                                    Map<String, String> pathParams) {
        // 读取请求体**原始字节**（二进制/非 UTF-8 原样可用；文本经 getPayloadText() 按 UTF-8 解码）
        byte[] body = request.content().isReadable()
            ? ByteBufUtil.getBytes(request.content()) : new byte[0];

        // 客户端 IP（未知连接 / 未解析地址返回 "unknown"）
        String clientIp = ChannelUtil.clientIp(ctx);

        // 请求头直接由 Netty 头一次遍历成大小写不敏感表（不在事件线程再建中间 Map）
        return HttpRequestContext.fromNettyHeaders(path, method, request.headers(), queryParams, body, pathParams, clientIp);
    }

    /** 发送 HTTP 响应：body 为**原始字节**（Content-Type 透传）。
     * 事件线程与业务线程（异步回调）均调用——Netty writeAndFlush 线程安全。 */
    private void sendResponse(ChannelHandlerContext ctx, FullHttpRequest request,
                              HttpResponseStatus status, byte[] bodyBytes, String contentType,
                              Map<String, String> extraHeaders) {
        // 「已回复」守卫：同一请求只回一次（防超时回调 + 迟到完成回调双回、keep-alive 串包）。
        // REQ_CTX 属性即守卫——谁先 getAndSet(null) 到非空谁负责回，后来者直接返回。
        ReqCtx rc = ctx.channel().attr(REQ_CTX).getAndSet(null);
        if (rc == null) {
            log.warn("同一请求的重复回包已忽略");
            return;
        }
        // 埋点：回包即记一次请求（状态码 ≥ 400 记失败——含未匹配交易的 404 与脚本报错）
        metrics.end(rc.t0, rc.group, rc.tx, status.code() >= 400);

        byte[] bytes = bodyBytes != null ? bodyBytes : new byte[0];
        DefaultFullHttpResponse response = new DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));

        // 脚本经 response.setHeader(...) 设的头要真正写上线（此前只写 Content-Type 等三个，其余静默丢弃）；
        // Content-Length/Connection/Transfer-Encoding 由本方法掌管，脚本值一律忽略。
        // 单个头名/值非法（含换行/控制字符）时 Netty 会抛异常——**逐头吞掉并告警**，别让整条响应发不出去。
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                String n = e.getKey();
                if (n == null || e.getValue() == null || isReservedHeader(n)) {
                    continue;
                }
                try {
                    response.headers().set(n, e.getValue());
                } catch (Exception ex) {
                    log.warn("忽略非法响应头 {}={}: {}", n, e.getValue(), ex.toString());
                }
            }
        }
        if (contentType != null) {
            try {
                response.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
            } catch (Exception ex) {
                log.warn("忽略非法 Content-Type: {}", contentType);
            }
        }
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        // Keep-Alive：请求要求连接复用则保持打开，否则写完即关（否则服务端这侧连接/FD 会一直挂着）
        boolean keepAlive = HttpUtil.isKeepAlive(request);
        response.headers().set(HttpHeaderNames.CONNECTION,
            keepAlive ? HttpHeaderValues.KEEP_ALIVE : HttpHeaderValues.CLOSE);

        if (keepAlive) {
            ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
        } else {
            ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
        }
    }

    /** 由服务器托管的响应头（长度/连接语义），脚本设定一律忽略。 */
    private static boolean isReservedHeader(String name) {
        return name.equalsIgnoreCase("content-length")
            || name.equalsIgnoreCase("connection")
            || name.equalsIgnoreCase("transfer-encoding");
    }

    /** 通道级异常处理：记录日志并关闭连接。 */
    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("HTTP 处理器异常", cause);
        // 请求还没回包就异常（写失败/解码错/断连）：补记一次**失败**，否则"在途数"只增不减
        ReqCtx rc = ctx.channel().attr(REQ_CTX).getAndSet(null);
        if (rc != null) {
            metrics.end(rc.t0, rc.group, rc.tx, true);
        }
        ctx.close();
    }
}
