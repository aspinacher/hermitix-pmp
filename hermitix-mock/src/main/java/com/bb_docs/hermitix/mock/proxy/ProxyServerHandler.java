package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.ChannelUtil;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyTransaction;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/**
 * 代理挡板请求处理器。
 *
 * <p>**线程上两段式**（这是"两段"的含义）——事件线程绝不阻塞：
 * <ol>
 *   <li><b>路由 + 埋点 + 提交业务池</b>（事件线程，轻量）；</li>
 *   <li><b>拦截 → 转发 → 记录 → 观测 → 回写</b>（业务线程）：
 *     <ul>
 *       <li>先跑拦截脚本（转发前，可选）：可指定下游 / 加出站头 / 短路自答；抛错按未拦截回落；</li>
 *       <li>先向上游发请求等响应。**之所以能安全地阻塞等待，是因为这里在业务线程、
 *           不在事件线程**——在事件线程 await 一个 Netty Promise 会抛
 *           {@code BlockingOperationException}（本项目实测踩过，是代理模式最容易犯的错）；</li>
 *       <li>再把上游响应填进响应上下文交脚本观测；脚本可改写要发回客户端的响应；</li>
 *       <li>最后写回客户端（Netty 写操作线程安全，可跨线程调用）。</li>
 *     </ul>
 *   </li>
 * </ol>
 *
 * <p>解耦要点：脚本超时/异常只让**观测**失败，已拿到的上游响应仍按原样回给客户端。
 * 未配上游（交易级与全局默认都没有）且拦截脚本未指定下游的交易走纯观测：只记录、不转发。
 * 链路阶段划分见《挡板运行时/06-代理挡板》§3（拦截/观测是三段，与此处的线程分段是两根轴）。
 */
public class ProxyServerHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private static final org.slf4j.Logger log =
        org.slf4j.LoggerFactory.getLogger(ProxyServerHandler.class);

    private final ProxyGroovyScriptEngine scriptEngine;
    private final ScriptExecutor scriptExecutor;
    private final Metrics metrics;
    /** 组名 → 记录器（有界 = 组数；组卸载后即使残留也不再被引用到）。 */
    private final Map<String, RequestRecorder> recorders = new ConcurrentHashMap<>();
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 均匀抖动（ms）。0 = 不延时。见《04》。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public ProxyServerHandler(ProxyGroovyScriptEngine scriptEngine, ScriptExecutor scriptExecutor,
                              Metrics metrics) {
        this(scriptEngine, scriptExecutor, metrics, 0, 0);
    }

    public ProxyServerHandler(ProxyGroovyScriptEngine scriptEngine, ScriptExecutor scriptExecutor,
                              Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        this.scriptEngine = scriptEngine;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = Math.max(0, responseDelayMs);
        this.responseDelayJitterMs = Math.max(0, responseDelayJitterMs);
    }

    /** 本次回写的全局延时（ms）：基准 + 均匀抖动（[0, jitter]）；两者皆 0 → 0。 */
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
        // **先建上下文、再 begin 埋点**：buildContext 里要做字节提取与 URI 解析，
        // 万一抛异常就不会留下「已 begin 未 end」的在途计数（begin/end 必须一一配对）。
        ProxyRequestContext reqCtx = buildContext(ctx, request);
        long t0 = metrics.begin();

        MatchResult match = scriptEngine.matchRequest(reqCtx.getMethod(), reqCtx.getPath());
        if (match == null) {
            metrics.end(t0, "", "", true);
            sendJson(ctx, request, HttpResponseStatus.NOT_FOUND,
                Map.of("error", "未找到匹配的代理交易: " + reqCtx.getMethod() + " " + reqCtx.getPath()));
            return;
        }
        final ProxyTransaction tx = (ProxyTransaction) match.transaction();

        try {
            // 借脚本业务池的线程与队列限额做转发主体（队列满 → 503）
            scriptExecutor.submitRaw(
                () -> handleOnBusinessThread(ctx, request, tx, reqCtx, t0),
                reqCtx.getMethod() + " " + reqCtx.getPath());
        } catch (RejectedExecutionException e) {
            metrics.end(t0, tx.getGroup(), tx.getName(), true);
            log.warn("代理业务池队列已满，回 503: {}/{}", tx.getGroup(), tx.getName());
            sendJson(ctx, request, HttpResponseStatus.SERVICE_UNAVAILABLE,
                Map.of("error", "服务繁忙", "hint", "代理业务队列已满，请稍后重试"));
        }
    }

    /** 业务线程主体：拦截 → 转发 → 记录 → 观测 → 回写。 */
    private void handleOnBusinessThread(ChannelHandlerContext ctx, FullHttpRequest request,
                                        ProxyTransaction tx, ProxyRequestContext reqCtx, long t0) {
        String group = tx.getGroup();
        String txName = tx.getName();
        boolean failed = false;
        // **同一个 respCtx 贯穿拦截/观测**：拦截脚本设的状态码与体（短路自答）必须保留到回写，
        // 否则「短路回 403 + 自答体」会被观测阶段的默认值覆盖掉。
        ProxyResponseContext respCtx = new ProxyResponseContext();
        try {
            // 1. **拦截（转发前）**：脚本可改写目标下游 / 短路（不转发）/ 改写请求本身。
            //    脚本抛错 → 按「未拦截」处理（回落静态配置），**不** 500 —— 转发不因观测脚本而死。
            if (tx.hasIntercept()) {
                try {
                    tx.executeIntercept(reqCtx, respCtx);
                } catch (Throwable t) {
                    log.warn("拦截脚本失败，按未拦截处理（回落静态 upstream）: {}/{} - {}", group, txName, t.toString());
                }
            }

            // 2. 决定最终下游（三态）：脚本**显式**置 null 才短路；跑了没设 → 回落静态 upstream
            Upstream target = resolveTarget(tx, reqCtx);
            boolean shortCircuited = reqCtx.isTargetExplicit() && target == null;
            UpstreamClient.Result upstream = null;
            long fwdStart = System.nanoTime();
            if (target != null && !shortCircuited) {
                upstream = UpstreamClient.forward(ctx.channel().eventLoop(), target,
                    reqCtx.getMethod(), target.target(reqCtx.getUri()),
                    mergedForwardHeaders(reqCtx), reqCtx.getPayload());
                if (!upstream.ok()) {
                    log.warn("转发上游失败: {}/{} -> {} : {}", group, txName,
                        target.describe(), upstream.error());
                }
            }
            long durationMs = (System.nanoTime() - fwdStart) / 1_000_000;

            // 3. 把上游响应填进同一个 respCtx（拦截脚本已设的值：短路场景不被覆盖）
            if (upstream != null && upstream.ok()) {
                respCtx.setUpstreamResult(upstream.status(), upstream.headers(), upstream.body());
                respCtx.setClientStatus(upstream.status());
                respCtx.setPayload(upstream.body());
                // 上游响应头**不在此处并入 respCtx**：那样会被单值 Map 压成一个值（多值 Set-Cookie 丢）。
                // 由 writeBack 直接读 upstreamHeaders（多值）为底、脚本头覆盖，见 writeBack。
            } else if (upstream != null) {
                respCtx.setUpstreamFailed(upstream.error());
                respCtx.setClientStatus(HttpResponseStatus.BAD_GATEWAY.code());
            } else {
                // 未转发（纯观测 / 短路自答）：脚本没设过响应时才补默认 200。
                // **判据是「是否显式设置过」而不是「体是否为空」**——204 No Content 按
                // HTTP 规范就是空体，按老的"空体则补 200"判据会把合法的 204 短路改成 200。
                if (!respCtx.isResponseExplicit()) {
                    respCtx.setClientStatus(HttpResponseStatus.OK.code());
                    respCtx.setPayload(new byte[0]);
                }
            }

            // 4. 记录（独立于脚本：脚本挂了也要记）
            //    未转发（短路自答 / 纯观测）时 upstream 为 null，此时必须记 **respCtx 里回给客户端的那份**
            //    ——否则短路 403 在 jsonl 里看着像 clientStatus=0、响应体为空，复盘时完全看不出被拒。
            try {
                record(group, tx, reqCtx, upstream, durationMs, respCtx);
            } catch (Throwable t) {
                log.warn("记录请求/响应失败（不影响回写）: {}/{} - {}", group, txName, t.toString());
            }

            // 5. 后置脚本观测；观测失败也要把上游响应回给客户端
            failed = (upstream != null) && (!upstream.ok() || upstream.status() >= 400);
            final ProxyResponseContext forScript = respCtx;
            try {
                scriptExecutor.submit(tx, reqCtx, forScript,
                    reqCtx.getMethod() + " " + reqCtx.getPath(),
                    response -> writeBack(ctx, request, (ProxyResponseContext) response),
                    reason -> {
                        log.warn("代理脚本观测失败（上游响应仍按原样回发）: {}/{} - {}", group, txName, reason);
                        writeBack(ctx, request, forScript);
                    });
            } catch (RejectedExecutionException e) {
                log.warn("脚本执行队列已满，上游响应按原样回发: {}/{}", group, txName);
                writeBack(ctx, request, forScript);
            }
        } catch (Throwable t) {
            // 兜底：任何意外异常都要回 502（别让客户端静默挂起），且埋点仍由 finally 收口
            failed = true;
            log.error("代理业务处理异常: {}/{}", group, txName, t);
            try {
                sendJson(ctx, request, HttpResponseStatus.BAD_GATEWAY,
                    Map.of("error", "代理内部错误", "tx", txName));
            } catch (Throwable ignored) {
                // 回写再失败也无法补救
            }
        } finally {
            // **必须在 finally**：begin 与 end 必须一一配对，否则异常路径会漏掉 end →
            // inFlight 只增不减（静默泄漏）；submitRaw 只记日志不重抛，不兜住会一直漏。
            metrics.end(t0, group, txName, failed);
        }
    }

    /**
     * 转发给上游的头 = 客户端原始头 **叠加** 拦截脚本的出站头（同名由脚本覆盖）。
     *
     * <p>不改客户端原始表（那是"收到的请求"的事实记录）；脚本改写落在副本上。
     */
    private static Map<String, List<String>> mergedForwardHeaders(ProxyRequestContext reqCtx) {
        Map<String, List<String>> merged = new java.util.LinkedHashMap<>();
        reqCtx.getHeaders().forEach((k, v) -> merged.put(k, v));
        reqCtx.getOutgoingHeaders().forEach((k, v) -> {
            if (v == null) {
                merged.remove(k);           // 脚本置 null = 删该头
            } else {
                merged.put(k, List.of(v));
            }
        });
        return merged;
    }

    /**
     * 最终转发目标：**拦截脚本显式指定 > 静态 upstream**。
     *
     * <p>三态语义：
     * <ul>
     *   <li>脚本**显式**设了目标（含置 null）→ 用脚本的（null = 短路）</li>
     *   <li>脚本跑了但没设 / 没有拦截 → 用静态 upstream（交易级 > 全局默认已归并）</li>
     * </ul>
     * 「跑了但没设」与「显式置 null」必须分开：前者是"按默认转发"，
     * 后者是"我故意不转发"。
     */
    private static Upstream resolveTarget(ProxyTransaction tx, ProxyRequestContext reqCtx) {
        if (reqCtx.isTargetExplicit()) {
            return reqCtx.getTargetUpstream();
        }
        return tx.upstream;
    }

    /**
     * 回写客户端。配了**全局响应延时**（pacing）则**调度到事件循环**、延时后再回写——不占业务线程
     * （三处调用点因此都自动带延时：观测回调 / 观测失败回落 / 队列满回落）。
     */
    private void writeBack(ChannelHandlerContext ctx, FullHttpRequest request,
                           ProxyResponseContext resp) {
        long d = globalDelayMs();
        if (d > 0) {
            ctx.executor().schedule(() -> doWriteBack(ctx, request, resp), d,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        } else {
            doWriteBack(ctx, request, resp);
        }
    }

    private void doWriteBack(ChannelHandlerContext ctx, FullHttpRequest request,
                             ProxyResponseContext resp) {
        byte[] body = resp.getResponseBytes() != null ? resp.getResponseBytes() : new byte[0];
        DefaultFullHttpResponse out = new DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1,
            HttpResponseStatus.valueOf(resp.getStatusCode()),
            Unpooled.wrappedBuffer(body));
        // 响应头组装：**上游多值头为底**（Set-Cookie 等可多个），**脚本头覆盖**同名。
        // 不用 respCtx.getHeaders() 单值表——那会压掉上游多值头。
        resp.getUpstreamHeaders().forEach((k, values) -> {
            if (values == null || isReserved(k)) {
                return;
            }
            for (String v : values) {
                out.headers().add(k, v);
            }
        });
        // 脚本设的头：set 语义覆盖同名（含把上游的同名多值整体替换为脚本的单值）
        resp.getHeaders().forEach((k, v) -> {
            if (!isReserved(k)) {
                try {
                    out.headers().set(k, v);
                } catch (Exception ignored) {
                    // 单个非法头不该让整条响应发不出
                }
            }
        });
        out.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.length);
        boolean keepAlive = HttpUtil.isKeepAlive(request);
        out.headers().set(HttpHeaderNames.CONNECTION,
            keepAlive ? HttpHeaderValues.KEEP_ALIVE : HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(out).addListener(
            keepAlive ? ChannelFutureListener.CLOSE_ON_FAILURE : ChannelFutureListener.CLOSE);
    }

    /**
     * 记一条。
     *
     * <p>**为什么要把 respCtx 也传进来**：未转发（短路自答 / 纯观测）时 {@code upstream == null}，
     * 记录里必须有"客户端实际拿到的那份响应"——它可能来自拦截脚本的自答（如 403 + BLOCKED）。
     * 只记 upstream 的话，短路在 jsonl 里表现为 {@code clientStatus=0}、响应体空，
     * 复盘时看不出请求其实被拒绝了。
     *
     * <p>转发成功时仍记**上游原文**（那是证据）；只有未转发才回落到 respCtx。
     */
    private void record(String group, ProxyTransaction tx, ProxyRequestContext req,
                        UpstreamClient.Result upstream, long durationMs,
                        ProxyResponseContext respCtx) {
        if (!tx.recordEnabled) {
            return;
        }
        // 记哪一份响应：转发了记上游原文；没转发记回给客户端的那份（脚本自答 / 观测改写）
        boolean forwarded = upstream != null;
        int upStatus = forwarded ? upstream.status() : 0;
        Map<String, List<String>> respHeaders = forwarded
            ? upstream.headers() : singleToMulti(respCtx.getHeaders());
        byte[] respBody = forwarded ? upstream.body()
            : (respCtx.getResponseBytes() != null ? respCtx.getResponseBytes() : new byte[0]);
        boolean ok = !forwarded || upstream.ok();
        int clientStatus = forwarded
            ? (ok ? upstream.status() : HttpResponseStatus.BAD_GATEWAY.code())
            : respCtx.getStatusCode();

        RequestRecorder r = recorders.computeIfAbsent(group,
            g -> new RequestRecorder(resolveDir(g, tx),
                scriptEngine.getDefaultMaxFileBytes(), scriptEngine.getDefaultMaxHistoryDays()));
        r.record(RequestRecorder.Entry.builder()
            .ts(Instant.now().toString())
            .group(group)
            .tx(tx.getName())
            .clientIp(req.getClientIp())
            .method(req.getMethod())
            .uri(req.getUri())
            .reqHeaders(lowerKeys(req.getHeaders()))
            .reqBody(req.getPayload())
            .upstreamStatus(upStatus)
            .respHeaders(lowerKeys(respHeaders))
            .respBody(respBody)
            .clientStatus(clientStatus)
            .durationMs(durationMs)
            .ok(ok)
            .note(upstream != null && !upstream.ok() ? upstream.error() : "")
            .build());
    }

    /**
     * 头名归一到**小写**后入记录（HTTP 头名大小写不敏感）。Go（`normalizeHeaders`）/Rust（hyper 本就把
     * 头名小写化）的记录已是小写，Java 若原样保留上游的规范性大小写（如 `Content-Type`），三端记录就会
     * 不一致，并影响「录制 → 声明式」生成的响应头大小写。故三端统一小写。
     */
    private static Map<String, List<String>> lowerKeys(Map<String, List<String>> in) {
        if (in == null || in.isEmpty()) {
            return in;
        }
        Map<String, List<String>> out = new LinkedHashMap<>(in.size());
        in.forEach((k, v) -> out.put(k.toLowerCase(java.util.Locale.ROOT), v));
        return out;
    }

    /** 基类的单值响应头表 → 记录用的多值表（未转发路径用；短路脚本通常只设一个头）。 */
    private static Map<String, List<String>> singleToMulti(Map<String, String> single) {        Map<String, List<String>> multi = new LinkedHashMap<>();
        if (single != null) {
            single.forEach((k, v) -> {
                if (v != null) {
                    multi.put(k, List.of(v));
                }
            });
        }
        return multi;
    }

    private Path resolveDir(String group, ProxyTransaction tx) {
        if (tx.hasRecordOverride()) {
            return Path.of(tx.recordDir);
        }
        return scriptEngine.getScriptRootDir().resolve("records").resolve(group);
    }

    private ProxyRequestContext buildContext(ChannelHandlerContext ctx, FullHttpRequest request) {
        byte[] body = request.content().isReadable()
            ? io.netty.buffer.ByteBufUtil.getBytes(request.content()) : new byte[0];
        Map<String, List<String>> headers = new LinkedHashMap<>();
        request.headers().forEach(e ->
            headers.computeIfAbsent(e.getKey().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                   .add(e.getValue()));
        return new ProxyRequestContext(request.method().name(), request.uri(),
            headers, body, null, ChannelUtil.clientIp(ctx));
    }

    private static boolean isReserved(String name) {
        return name.equalsIgnoreCase("content-length")
            || name.equalsIgnoreCase("connection")
            || name.equalsIgnoreCase("transfer-encoding");
    }

    private void sendJson(ChannelHandlerContext ctx, FullHttpRequest request,
                          HttpResponseStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = com.bb_docs.hermitix.mock.server.base.Json.MAPPER.writeValueAsString(body)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            bytes = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        DefaultFullHttpResponse resp = new DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        boolean keepAlive = HttpUtil.isKeepAlive(request);
        resp.headers().set(HttpHeaderNames.CONNECTION,
            keepAlive ? HttpHeaderValues.KEEP_ALIVE : HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(resp).addListener(
            keepAlive ? ChannelFutureListener.CLOSE_ON_FAILURE : ChannelFutureListener.CLOSE);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("代理处理器异常", cause);
        ctx.close();
    }
}
