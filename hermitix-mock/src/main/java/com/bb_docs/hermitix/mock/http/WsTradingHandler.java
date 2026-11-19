package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * WebSocket 会话处理器（M08）：握手成功后挂入 pipeline——
 * **每条文本消息执行一次交易脚本**（request 的 payload=消息文本；uri/查询参数/升级头
 * 随会话带入），响应载荷以文本帧回推。走与 HTTP 相同的业务池、超时、指标（组+交易）。
 *
 * <p>会话生命周期：{@code channelInactive} 即结束（本 handler 随 pipeline 移除）——
 * 无会话注册表，断连清理即连接状态自然回收；服务端主动推送（JOB→WS 广播）列入 P2。
 * 二进制帧按不支持回错误文本（语义子集：文本帧）。
 */
class WsTradingHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

    private static final Logger log = LoggerFactory.getLogger(WsTradingHandler.class);

    /** 诊断计数（测试引用）：channelRead0 实际收到的文本帧数。 */
    static final java.util.concurrent.atomic.AtomicInteger DEBUG_RECEIVED =
        new java.util.concurrent.atomic.AtomicInteger();

    private final HttpGroovyScriptEngine.HttpTransaction transaction;
    private final ScriptExecutor scriptExecutor;
    private final Metrics metrics;
    private final String uri;
    private final Map<String, List<String>> queryParams;
    private final io.netty.handler.codec.http.HttpHeaders upgradeHeaders;
    private final String clientIp;
    /** WS 会话注册表（断连摘除；null = 未接入推送）。 */
    private final com.bb_docs.hermitix.mock.server.base.WsSessionRegistry registry;

    WsTradingHandler(HttpGroovyScriptEngine.HttpTransaction transaction, ScriptExecutor scriptExecutor,
                     Metrics metrics, String uri, Map<String, List<String>> queryParams,
                     io.netty.handler.codec.http.HttpHeaders upgradeHeaders, String clientIp,
                     com.bb_docs.hermitix.mock.server.base.WsSessionRegistry registry) {
        this.transaction = transaction;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.uri = uri;
        this.queryParams = queryParams;
        this.upgradeHeaders = upgradeHeaders;
        this.clientIp = clientIp;
        this.registry = registry;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame frame) {
        DEBUG_RECEIVED.incrementAndGet();   // 诊断：handler 是否真的收到帧（测试断言引用）
        long t0 = metrics.begin();
        String group = transaction.getGroup();
        String tx = transaction.getName();
        HttpRequestContext req = HttpRequestContext.fromNettyHeaders(uri, HttpMethod.POST, upgradeHeaders,
            queryParams, frame.text().getBytes(StandardCharsets.UTF_8), Map.of(), clientIp);
        HttpResponseContext resp = new HttpResponseContext();
        try {
            scriptExecutor.submit(transaction, req, resp, "ws " + uri,
                done -> {
                    metrics.end(t0, group, tx, false);
                    String text = new String(done.getResponseBytes(), StandardCharsets.UTF_8);
                    ctx.writeAndFlush(new TextWebSocketFrame(text));
                },
                reason -> {
                    metrics.end(t0, group, tx, true);
                    ctx.writeAndFlush(new TextWebSocketFrame("ERROR: " + (reason == null ? "" : reason)));
                });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            metrics.end(t0, group, tx, true);
            ctx.writeAndFlush(new TextWebSocketFrame("ERROR: 服务繁忙（脚本执行队列已满）"));
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (msg instanceof WebSocketFrame && !(msg instanceof TextWebSocketFrame)) {
            // 语义子集：文本帧；二进制/Ping 之外的帧回可读错误（Ping/Pong 由握手后的编解码自动处理）
            log.debug("WS 收到非文本帧（{}），忽略: {}", msg.getClass().getSimpleName(), uri);
            return;
        }
        super.channelRead(ctx, msg);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        if (registry != null) {
            registry.unregister(ctx.channel());   // M08：断连摘除（主动推送不再发给该连接）
        }
        log.info("WS 会话断开: {}/{}", transaction.getGroup(), transaction.getName());
        ctx.fireChannelInactive();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("WS 会话异常，关闭连接: {} — {}", uri, cause.toString());
        ctx.close();
    }
}
