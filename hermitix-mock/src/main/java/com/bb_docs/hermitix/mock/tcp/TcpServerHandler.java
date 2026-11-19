package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.FaultSpec;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.route.RouteStrategy;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.RejectedExecutionException;

/**
 * TCP 请求处理器（异步执行模型）
 *
 * <p>事件线程只做：路由匹配 → 提交脚本执行器。脚本在业务线程池执行
 * （银行协议交易响应时间长短不一，同步执行会占满共享 worker 线程组，
 * 拖垮所有端口的编解码），完成后经回调 writeAndFlush 写回
 * （Netty 写操作线程安全，可跨线程调用）。
 *
 * <p>⚠️ 写回前不检查连接存活：连接已关时 writeAndFlush 失败仅记日志，
 * 由 CLOSE_ON_FAILURE 语义兜底——业务池中的在途脚本不会因客户端断连报错。
 */
public class TcpServerHandler extends ChannelInboundHandlerAdapter {

    private static final Logger log = LoggerFactory.getLogger(TcpServerHandler.class);

    private final TcpGroovyScriptEngine scriptEngine;
    private final RouteStrategy routeStrategy;
    private final TcpServerBootstrap bootstrap;
    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级，按 (组, 交易) 记数）。 */
    private final Metrics metrics;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 均匀抖动（ms）。0 = 不延时。见《04》。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public TcpServerHandler(TcpGroovyScriptEngine scriptEngine,
                            RouteStrategy routeStrategy,
                            TcpServerBootstrap bootstrap,
                            ScriptExecutor scriptExecutor,
                            Metrics metrics) {
        this(scriptEngine, routeStrategy, bootstrap, scriptExecutor, metrics, 0, 0);
    }

    public TcpServerHandler(TcpGroovyScriptEngine scriptEngine,
                            RouteStrategy routeStrategy,
                            TcpServerBootstrap bootstrap,
                            ScriptExecutor scriptExecutor,
                            Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        this.scriptEngine = scriptEngine;
        this.routeStrategy = routeStrategy;
        this.bootstrap = bootstrap;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = Math.max(0, responseDelayMs);
        this.responseDelayJitterMs = Math.max(0, responseDelayJitterMs);
    }

    /** 本次应答的全局延时（ms）：基准 + 均匀抖动（[0, jitter]）；两者皆 0 → 0。 */
    private long globalDelayMs() {
        if (responseDelayMs <= 0 && responseDelayJitterMs <= 0) {
            return 0;
        }
        long jitter = responseDelayJitterMs > 0
            ? java.util.concurrent.ThreadLocalRandom.current().nextLong(responseDelayJitterMs + 1L) : 0;
        return responseDelayMs + jitter;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof TcpRequestContext)) {
            ctx.fireChannelRead(msg);
            return;
        }

        TcpRequestContext request = (TcpRequestContext) msg;
        long t0 = metrics.begin();     // 埋点：一帧请求的开始（下面每条路径都会 end）

        try {
            // 1. 路由匹配（事件线程——轻量）
            MatchResult matchResult = routeStrategy.match(request, scriptEngine);

            if (matchResult == null) {
                // 未找到匹配路由
                handleNoRoute(ctx, request);
                metrics.end(t0, "", "", true);
                return;
            }

            final String group = matchResult.transaction().getGroup();
            final String tx = matchResult.transaction().getName();

            // M05 故障注入：**提交前判一次**（每请求恰一次计数），结果带入写回回调——
            // disconnect 在此直接断连（不提交脚本）；garbage/partial 是破坏型（脚本照跑，
            // 在写回回调里破坏载荷——模拟「下游回了坏报文/半包」）。
            FaultSpec fault = matchResult.transaction().getFaultSpec();
            final boolean faultFire = fault != null && fault.shouldFire();
            if (faultFire && "disconnect".equals(fault.tcpMode())) {
                metrics.recordFault(group, tx);
                metrics.end(t0, group, tx, true);   // 该请求以故障告终
                log.info("故障注入[disconnect]: {}/{}，关闭连接 {}",
                    group, tx, request.getAttribute("connectionId"));
                ctx.close();
                return;
            }
            if (faultFire && fault.tcpMode() == null) {
                // HTTP 节配置落到了 TCP 交易上（或 mode 缺失）：按无故障处理并说明
                log.warn("故障注入配置对 TCP 无效（缺 tcp.mode），按无故障处理: {}/{}", group, tx);
            }
            final FaultSpec breakSpec = faultFire && fault.tcpMode() != null ? fault : null;
            final Object connId = request.getAttribute("connectionId");

            // M09 声明式（iso8583）：**不跑脚本**——按 response: 节渲染响应头后，
            // 走与脚本完成**同一条写回路径**（破坏注入与 pacing 全部叠加生效）
            if (matchResult.transaction() instanceof TcpGroovyScriptEngine.TcpTransaction tt
                    && tt.getFixedResponse() != null) {
                TcpResponseContext declared = tt.getFixedResponse().render(request);
                log.info("声明式响应（无脚本）: {}/{}（{} 个头）", group, tx, tt.getFixedResponse().headerCount());
                writeBack(ctx, t0, group, tx, declared, breakSpec, connId);
                return;
            }

            // 2. 异步执行脚本；完成回调写回（业务线程）
            TcpResponseContext response = new TcpResponseContext();
            String description = "tcp " + request.getAttribute("connectionId");
            scriptExecutor.submit(matchResult.transaction(), request, response, description,
                done -> {
                    TcpResponseContext out;
                    if (done instanceof TcpResponseContext tcp) {
                        out = tcp;
                    } else {
                        out = new TcpResponseContext();
                        out.setPayload(done.getResponseBytes());
                    }
                    writeBack(ctx, t0, group, tx, out, breakSpec, connId);
                },
                reason -> {
                    try {
                        metrics.end(t0, group, tx, true);
                        TcpResponseContext err = new TcpResponseContext();
                        err.setPayloadText("ERROR: " + reason);
                        ctx.writeAndFlush(err);
                    } catch (Exception e) {
                        log.error("TCP 错误回包回调异常，连接 {}", request.getAttribute("connectionId"), e);
                    }
                });

        } catch (RejectedExecutionException e) {
            log.warn("脚本执行队列已满，回 ERROR 帧: 连接 {}",
                request.getAttribute("connectionId"));
            metrics.end(t0, "", "", true);   // 提交前失败，接口未知
            TcpResponseContext busy = new TcpResponseContext();
            busy.setPayloadText("ERROR: 服务繁忙（脚本执行队列已满）");
            ctx.writeAndFlush(busy);
        } catch (Exception e) {
            // 路由/提交异常（事件线程内）
            log.error("交易执行异常，连接 {}",
                request.getAttribute("connectionId"), e);

            metrics.end(t0, "", "", true);
            TcpResponseContext errorResponse = new TcpResponseContext();
            errorResponse.setPayloadText("ERROR: " + e.getMessage());
            ctx.writeAndFlush(errorResponse);
        }
    }

    /**
     * 写回（M09）：脚本完成回调与声明式响应**共用**——失败计数、破坏注入（M05）、
     * pacing 延时、写回。统一在此，故障/延时语义对两类来源完全一致。
     */
    private void writeBack(ChannelHandlerContext ctx, long t0, String group, String tx,
                           TcpResponseContext done, FaultSpec breakSpec, Object connectionId) {
        try {
            metrics.end(t0, group, tx, false);
            com.bb_docs.hermitix.mock.server.contract.ResponseContext out;
            if (breakSpec != null) {
                metrics.recordFault(group, tx);
                byte[] broken = breakSpec.applyTcpBreak(done.getResponseBytes());
                TcpResponseContext damaged = new TcpResponseContext();
                damaged.setPayload(broken);
                out = damaged;
                log.info("故障注入[{}]: {}/{}（正常 {} 字节 → 注入后 {} 字节）",
                    breakSpec.tcpMode(), group, tx,
                    done.getResponseBytes().length, broken.length);
            } else {
                out = done;
            }
            // 全局延时（pacing）：调度到事件循环、延时后再回写（不在业务线程 sleep）
            long d = globalDelayMs();
            if (d > 0) {
                ctx.executor().schedule(() -> ctx.writeAndFlush(out), d,
                    java.util.concurrent.TimeUnit.MILLISECONDS);
            } else {
                ctx.writeAndFlush(out);
            }
        } catch (Exception e) {
            // 回调在**业务线程**执行，异常逃逸即静默丢响应
            log.error("TCP 回包回调异常，连接 {}", connectionId, e);
        }
    }

    /**
     * 无匹配路由处理
     */
    private void handleNoRoute(ChannelHandlerContext ctx, TcpRequestContext request) {
        log.warn("未找到匹配交易，连接 {} (协议: {})",
            request.getAttribute("connectionId"), request.getProtocol());

        TcpResponseContext errorResponse = new TcpResponseContext();
        errorResponse.setPayloadText("ERROR: No transaction mapped for this request");
        ctx.writeAndFlush(errorResponse);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        // 连接关闭，清理连接级路由绑定
        String connectionId = ctx.channel().id().asLongText();

        // 通知 bootstrap 移除连接
        if (bootstrap != null) {
            bootstrap.unregisterConnection(connectionId);
        }

        // 通知路由策略清理连接级状态（组合策略会转发给子策略——connection 绑定不再按连接泄漏）
        routeStrategy.onConnectionClosed(connectionId);

        log.debug("连接已关闭: {}", connectionId);
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("TCP 处理器异常，连接 {}",
            ctx.channel().id().asLongText(), cause);
        ctx.close();
    }
}