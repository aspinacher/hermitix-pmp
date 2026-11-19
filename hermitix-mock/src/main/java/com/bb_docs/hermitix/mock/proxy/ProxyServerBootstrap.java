package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestDecoder;
import io.netty.handler.codec.http.HttpResponseEncoder;
import io.netty.handler.codec.http.HttpServerExpectContinueHandler;

/**
 * 代理挡板 Netty 装配： pipeline 与 HTTP 挡板同构（客户端侧就是在发 HTTP）。
 *
 * <p>出站方向不在这条 pipeline 上——转发由 {@link UpstreamClient} 按请求独立建连，
 * 故这里只需要服务端解码/编码与业务 handler。
 */
public class ProxyServerBootstrap extends AbstractNettyServerBootstrap<ProxyGroovyScriptEngine> {

    private final int maxContentLength;
    private final ScriptExecutor scriptExecutor;
    private final Metrics metrics;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）。见 {@link ProxyServerHandler}。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public ProxyServerBootstrap(int port, ProxyGroovyScriptEngine scriptEngine,
                                io.netty.channel.EventLoopGroup bossGroup,
                                io.netty.channel.EventLoopGroup workerGroup,
                                int maxContentLength, ScriptExecutor scriptExecutor,
                                Metrics metrics) {
        this(port, scriptEngine, bossGroup, workerGroup, maxContentLength, scriptExecutor,
            metrics, 0, 0);
    }

    /** 另带**全局响应延时**（类 LoadRunner pacing）的重载。 */
    public ProxyServerBootstrap(int port, ProxyGroovyScriptEngine scriptEngine,
                                io.netty.channel.EventLoopGroup bossGroup,
                                io.netty.channel.EventLoopGroup workerGroup,
                                int maxContentLength, ScriptExecutor scriptExecutor,
                                Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        super(port, scriptEngine, bossGroup, workerGroup);
        this.maxContentLength = maxContentLength;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = responseDelayMs;
        this.responseDelayJitterMs = responseDelayJitterMs;
    }

    @Override
    protected String serverName() {
        return "PROXY";
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast("decoder", new HttpRequestDecoder());
        pipeline.addLast("encoder", new HttpResponseEncoder());
        // 与 HTTP 挡板同：大 POST（curl >1KB 默认带）会先发头等 100-continue，
        // 缺此处理器则聚合器静默等 body、客户端白等超时。
        pipeline.addLast("expect", new HttpServerExpectContinueHandler());
        pipeline.addLast("aggregator", new HttpObjectAggregator(maxContentLength));
        pipeline.addLast("handler", new ProxyServerHandler(
            scriptEngine, scriptExecutor, metrics, responseDelayMs, responseDelayJitterMs));
    }
}
