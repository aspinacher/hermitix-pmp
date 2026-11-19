package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.GroupEndpoint;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.tcp.codec.CodecFactory;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolDecoder;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolEncoder;
import com.bb_docs.hermitix.mock.server.tcp.route.RouteStrategy;
import com.bb_docs.hermitix.mock.server.tcp.route.RouteStrategyFactory;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TCP Server 启动器。
 * 继承 {@link AbstractNettyServerBootstrap}，复用通用的 Netty 生命周期。
 *
 * <p>编解码器为交易组维度配置：构造时按 codecType/codecConfig 经
 * {@link CodecFactory} 创建本端口专属的编解码器实例。
 * boss/worker 线程组由 Starter 注入，多端口共用同一套共享线程池。
 */
public class TcpServerBootstrap extends AbstractNettyServerBootstrap<TcpGroovyScriptEngine> {

    private final String groupName;
    private final String codecType;
    private final Map<String, Object> codecConfig;
    private final String routeStrategy;
    private final Map<String, Object> routeConfig;

    private final RouteStrategy routeStrategyInstance;
    /** 脚本业务线程池（异步执行，Starter 持有并释放）。 */
    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级）：交处理器按 (组, 交易) 记数。 */
    private final Metrics metrics;
    private final TcpProtocolDecoder decoder;
    private final TcpProtocolEncoder encoder;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）。见 {@link TcpServerHandler}。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    // 连接 ID -> Channel 映射（用于连接级路由）
    private final Map<String, Channel> connectionChannels = new ConcurrentHashMap<>();

    public TcpServerBootstrap(int port, TcpGroovyScriptEngine scriptEngine,
                              EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                              String groupName,
                              String codecType, Map<String, Object> codecConfig,
                              String routeStrategy, Map<String, Object> routeConfig,
                              ScriptExecutor scriptExecutor,
                              Metrics metrics) {
        this(port, scriptEngine, bossGroup, workerGroup, groupName, codecType, codecConfig,
            routeStrategy, routeConfig, scriptExecutor, metrics, 0, 0);
    }

    /** 另带**全局响应延时**（类 LoadRunner pacing）的重载：基准 + 抖动（ms）。 */
    public TcpServerBootstrap(int port, TcpGroovyScriptEngine scriptEngine,
                              EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                              String groupName,
                              String codecType, Map<String, Object> codecConfig,
                              String routeStrategy, Map<String, Object> routeConfig,
                              ScriptExecutor scriptExecutor,
                              Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        super(port, scriptEngine, bossGroup, workerGroup);
        // 多端口共享同一引擎：热加载由 TcpServerStarter 统一管理，端口 bootstrap 不碰——
        // 否则任一端口拆除会 stopHotReload（关死共享扫描调度器），热加载永久失效。
        this.manageEngineHotReload = false;
        this.groupName = groupName;
        this.codecType = codecType != null ? codecType : "fixed-header";
        this.codecConfig = codecConfig != null ? codecConfig : new HashMap<>();
        this.routeStrategy = routeStrategy != null ? routeStrategy : "port";
        this.routeConfig = routeConfig != null ? routeConfig : new HashMap<>();
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = responseDelayMs;
        this.responseDelayJitterMs = responseDelayJitterMs;

        TcpProtocolDecoder codec = CodecFactory.create(this.codecType, this.codecConfig);
        this.decoder = codec;
        this.encoder = (TcpProtocolEncoder) codec;
        this.routeStrategyInstance = new RouteStrategyFactory().createStrategy(this.routeStrategy, this.routeConfig);

        log.info("TCP 端口 {} 编解码器: {}，路由策略: {}",
            port, this.codecType, routeStrategyInstance.getName());
    }

    /** 当前端点配置是否与新端点不同（端口重建判断）。**含所属组** —— 端口在组之间易主
     *  （如 alpha.zip→beta.zip 同端口同 codec）时也须重建，否则端口仍按旧组名路由、请求全落空。 */
    public boolean isEndpointChanged(GroupEndpoint endpoint) {
        return !Objects.equals(codecType, endpoint.codecType())
            || !Objects.equals(codecConfig, endpoint.codecConfig())
            || !Objects.equals(groupName, endpoint.groupName());
    }

    /** 本端口所属组的编解码器类型。 */
    public String getCodecType() {
        return codecType;
    }

    @Override
    protected String serverName() {
        return "TCP";
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        // 编解码器（本端口所属组的配置）
        pipeline.addLast("decoder", new TcpProtocolDecoderAdapter(decoder));
        pipeline.addLast("encoder", new TcpProtocolEncoderAdapter(encoder));
        // 业务处理器
        pipeline.addLast("handler", new TcpServerHandler(scriptEngine, routeStrategyInstance, this,
            scriptExecutor, metrics, responseDelayMs, responseDelayJitterMs));
    }

    // 连接管理（用于连接级路由）
    public void registerConnection(String connectionId, Channel channel) {
        connectionChannels.put(connectionId, channel);
    }

    public void unregisterConnection(String connectionId) {
        connectionChannels.remove(connectionId);
    }

    public Channel getConnection(String connectionId) {
        return connectionChannels.get(connectionId);
    }
}