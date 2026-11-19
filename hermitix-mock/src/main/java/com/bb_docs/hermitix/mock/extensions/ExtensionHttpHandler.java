package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.CharsetUtil;

import java.util.Map;

/**
 * 扩展服务化层的 **HTTP 分发入口**（{@code ExtensionDispatcher} 的 Netty 那一层）。
 *
 * <p>两条路径，对应《02》§1.1 的主契约：
 * <ul>
 *   <li>{@code GET  /__api} → 自描述 JSON（客户端唯一的寻址依据）；</li>
 *   <li>{@code POST /<类全限定名>/<方法名>} body {@code {"args":[...]}} → 调用并回
 *       {@code {"result":...}} 或 {@code {"error":{"type":...,"message":...}}}。</li>
 * </ul>
 *
 * <p>线程模型与其它协议一致：**事件线程只做路由 + 埋点 + 提交业务池**，方法调用在业务线程。
 * 用户 jar 的方法可能慢/可能死循环——占着事件线程会把同进程所有连接的编解码拖垮
 * （这正是 {@code ScriptExecutor} 存在的理由）。
 *
 * <p>**本 handler 可挂两个位置，行为必须都自洽**：独立端口时认全部路径；
 * 挂在 httpServer 管道里（交易 handler 之前）时只能认自己那两条路径，
 * 其它一律 {@code ctx.fireChannelRead} 续传——否则交易路由会被它截走。
 */
public final class ExtensionHttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private final ExtensionLoader loader;
    private final ScriptExecutor executor;
    private final Metrics metrics;

    public ExtensionHttpHandler(ExtensionLoader loader,
                                ScriptExecutor executor, Metrics metrics) {
        this.loader = loader;
        this.executor = executor;
        this.metrics = metrics;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (!(msg instanceof FullHttpRequest request)) {
            ctx.fireChannelRead(msg);
            return;
        }
        String path = request.uri();
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }

        // 只认自己那两条路径；其它一律续传，**不放行给 Java 的后续 handler**——
        // 这不是可选的优化：本 handler 挂在 httpServer 管道里（交易 handler 之前），
        // 截走交易路由会让交易突然全 404，且只在启用了扩展时才出现。
        if (!"/__api".equals(path)) {
            String body = path.startsWith("/") ? path.substring(1) : path;
            int slash = body.indexOf('/');
            if (slash < 0 || slash == body.length() - 1) {
                ctx.fireChannelRead(request);   // 形状不像 /类/方法
                return;
            }
            String service = body.substring(0, slash);
            if (!loader.discovery().containsKey(service)) {
                // 服务未上线 ⇒ 这不是扩展调用，续传
                // （提前判能少一次 submitRaw，也避免把交易路径误记成扩展的 404）
                ctx.fireChannelRead(request);
                return;
            }
        }
        // 是本层的：交给 channelRead0（SimpleChannelInboundHandler 会负责释放）
        super.channelRead(ctx, request);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        String path = request.uri();
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        if ("/__api".equals(path)) {
            long t0 = metrics.begin();
            metrics.end(t0, "__api", "__api", false);
            sendJson(ctx, HttpResponseStatus.OK, ExtensionDispatcher.apiDocJson(loader.discovery()));
            return;
        }

        // 走到这里说明「本层该处理」的判定已在 channelRead 做过。
        // 下面这段是**兜底**：万一将来有人直接调 channelRead0（或改了上面的判定忘了同步），
        // 也不至于把形状奇怪的请求当成扩展调用、回一个语义不明的错。
        String body = path.startsWith("/") ? path.substring(1) : path;
        int slash = body.indexOf('/');
        if (slash < 0 || slash == body.length() - 1) {
            metrics.end(metrics.begin(), "__api", path, true);
            sendJson(ctx, HttpResponseStatus.NOT_FOUND,
                ExtensionDispatcher.errorJson("BadPath", "路径应为 /<类全限定名>/<方法名>"));
            return;
        }
        String service = body.substring(0, slash);
        String targetMethod = body.substring(slash + 1);
        if (!loader.discovery().containsKey(service)) {
            metrics.end(metrics.begin(), "__api", path, true);
            sendJson(ctx, HttpResponseStatus.NOT_FOUND,
                ExtensionDispatcher.errorJson("NotFound", "未知服务: " + service));
            return;
        }

        long t0 = metrics.begin();
        String jsonBody = request.content().toString(CharsetUtil.UTF_8);

        // 在业务线程做调用（事件线程不阻塞）
        executor.submitRaw(() -> {
            try {
                ExtensionDispatcher.Plan plan =
                    ExtensionDispatcher.dispatch(loader.discovery(), service, targetMethod, jsonBody);
                // 按服务名找扩展（不能拿 plan.service() 直接索引 loaded()——那是以 jar 名为键的）
                ExtensionLoader.Extension ext = loader.extensionOf(plan.service());
                if (ext == null) {
                    // 理论上不会：dispatch 刚在 discovery 里找到。防御一下，别 NPE 到事件线程外
                    metrics.end(t0, service, targetMethod, true);
                    sendJson(ctx, HttpResponseStatus.NOT_FOUND,
                        ExtensionDispatcher.errorJson("NotFound", "服务已卸载: " + plan.service()));
                    return;
                }
                Object result = ExtensionInvoker.invoke(ext, plan);
                metrics.end(t0, plan.service(), plan.method(), false);
                sendJson(ctx, HttpResponseStatus.OK,
                    ExtensionDispatcher.resultJson(result));
            } catch (ExtensionDispatcher.UnknownService
                     | ExtensionDispatcher.UnknownMethod e) {
                metrics.end(t0, service, targetMethod, true);
                sendJson(ctx, HttpResponseStatus.NOT_FOUND,
                    ExtensionDispatcher.errorJson("NotFound", e.getMessage()));
            } catch (IllegalArgumentException e) {
                metrics.end(t0, service, targetMethod, true);
                sendJson(ctx, HttpResponseStatus.BAD_REQUEST,
                    ExtensionDispatcher.errorJson("BadRequest", e.getMessage()));
            } catch (Exception e) {
                // 执行期异常（用户 jar 的方法抛的）：type 留全限定名便于排障，**不堆栈外泄**
                metrics.end(t0, service, targetMethod, true);
                sendJson(ctx, HttpResponseStatus.INTERNAL_SERVER_ERROR,
                    ExtensionDispatcher.errorJson(e.getClass().getName(), e.getMessage()));
            }
        }, "扩展调用 " + service + "." + targetMethod);
    }

    /** 写回 JSON 响应。重复回包（超时后又迟到完成）由 {@code sendJson} 之外无守卫——
     *  业务池任务同一请求只会提交一次，故不需要 REQ_CTX 那套。 */
    private void sendJson(ChannelHandlerContext ctx, HttpResponseStatus status, String body) {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(CharsetUtil.UTF_8);
        DefaultFullHttpResponse response = new DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        // 写失败（客户端提前断开）只让 Netty 自己记；不 try/catch 也不加空 listener——
        // 这与其它协议的 CLOSE_ON_FAILURE 口径一致，且失败时 promise 已失败、我们无需再做什么。
        ctx.writeAndFlush(response);
    }
}
