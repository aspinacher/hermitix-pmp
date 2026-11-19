package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrameDecoder;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrameEncoder;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MQ Server（STOMP 1.2）Netty 启动器。
 * 复用 {@link AbstractNettyServerBootstrap} 的通用 Netty 生命周期，
 * 仅配置 STOMP 编解码管道与 MQ 业务处理器。
 */
public class MqServerBootstrap extends AbstractNettyServerBootstrap<MqGroovyScriptEngine> {

    // destination -> (订阅键[连接标识|订阅id] -> 订阅)
    private final Map<String, Map<String, MqServerHandler.Sub>> subscriptions = new ConcurrentHashMap<>();

    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级）：交处理器按 (组, 交易) 记数。 */
    private final Metrics metrics;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）。见 {@link MqServerHandler}。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public MqServerBootstrap(int port, MqGroovyScriptEngine scriptEngine,
                             EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                             ScriptExecutor scriptExecutor, Metrics metrics) {
        this(port, scriptEngine, bossGroup, workerGroup, scriptExecutor, metrics, 0, 0);
    }

    /** 另带**全局响应延时**（类 LoadRunner pacing）的重载。 */
    public MqServerBootstrap(int port, MqGroovyScriptEngine scriptEngine,
                             EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                             ScriptExecutor scriptExecutor, Metrics metrics,
                             int responseDelayMs, int responseDelayJitterMs) {
        super(port, scriptEngine, bossGroup, workerGroup);
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = responseDelayMs;
        this.responseDelayJitterMs = responseDelayJitterMs;
    }

    @Override
    protected String serverName() {
        return "MQ";
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast("stomp-decoder", new StompFrameDecoder());
        pipeline.addLast("stomp-encoder", new StompFrameEncoder());
        pipeline.addLast("handler", new MqServerHandler(
            scriptEngine, subscriptions, scriptExecutor, metrics, responseDelayMs, responseDelayJitterMs));
    }
}