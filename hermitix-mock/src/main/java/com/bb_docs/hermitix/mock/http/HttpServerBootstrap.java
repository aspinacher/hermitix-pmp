package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.extensions.ExtensionHttpHandler;
import com.bb_docs.hermitix.mock.server.extensions.ExtensionLoader;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestDecoder;
import io.netty.handler.codec.http.HttpResponseEncoder;
import io.netty.handler.codec.http.HttpServerExpectContinueHandler;

/**
 * HTTP Server 启动器。
 * 继承 {@link AbstractNettyServerBootstrap}，复用通用的 Netty 生命周期，
 * 仅配置 HTTP 编解码管道。线程组由 Starter 注入并管理生命周期。
 *
 * <p>脚本执行经 {@link ScriptExecutor} 异步卸载（交易响应时间长短不一，
 * 同步执行会占满事件线程），执行器由 Starter 持有并在 shutdown 释放。
 */
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HttpServerBootstrap extends AbstractNettyServerBootstrap<HttpGroovyScriptEngine> {

    private static final Logger log = LoggerFactory.getLogger(HttpServerBootstrap.class);

    private final int maxContentLength;
    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级）：交处理器按 (组, 交易) 记数。 */
    private final Metrics metrics;
    /** 扩展服务化层；{@code null} = 未启用（默认）。 */
    private final ExtensionLoader extensionLoader;
    /** 扩展 jar 的周期扫描间隔（秒）；0 = 只首次装载、不热扫。 */
    private final int scanIntervalSeconds;
    /** 扩展扫描的定时器（daemon；shutdown 时关）。 */
    private final java.util.concurrent.ScheduledExecutorService scanTimer;
    /** 全局响应延时（pacing）：基准 + 抖动（ms）。见 {@link HttpServerHandler} / 《05》§3.4。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public HttpServerBootstrap(int port, HttpGroovyScriptEngine scriptEngine,
                                EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                                int maxContentLength, ScriptExecutor scriptExecutor,
                                Metrics metrics) {
        this(port, scriptEngine, bossGroup, workerGroup, maxContentLength,
            scriptExecutor, metrics, null, 0);
    }

    /**
     * @param extensionLoader 扩展服务化层；{@code null} 或目录下无 jar 时该功能不介入
     *                        （行为与不扩展时完全一致）
     */
    public HttpServerBootstrap(int port, HttpGroovyScriptEngine scriptEngine,
                                EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                                int maxContentLength, ScriptExecutor scriptExecutor,
                                Metrics metrics, ExtensionLoader extensionLoader,
                                int scanIntervalSeconds) {
        this(port, scriptEngine, bossGroup, workerGroup, maxContentLength, scriptExecutor,
            metrics, extensionLoader, scanIntervalSeconds, 0, 0);
    }

    /** 另带**全局响应延时**（pacing）的重载：{@code responseDelayMs} 基准 + {@code responseDelayJitterMs} 抖动。 */
    public HttpServerBootstrap(int port, HttpGroovyScriptEngine scriptEngine,
                                EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                                int maxContentLength, ScriptExecutor scriptExecutor,
                                Metrics metrics, ExtensionLoader extensionLoader,
                                int scanIntervalSeconds, int responseDelayMs, int responseDelayJitterMs) {
        super(port, scriptEngine, bossGroup, workerGroup);
        this.maxContentLength = maxContentLength;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.extensionLoader = extensionLoader;
        this.scanIntervalSeconds = scanIntervalSeconds;
        this.responseDelayMs = responseDelayMs;
        this.responseDelayJitterMs = responseDelayJitterMs;
        this.scanTimer = extensionLoader != null
            ? java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "http-extensions-scan");
                t.setDaemon(true);
                return t;
            })
            : null;
    }

    @Override
    protected String serverName() {
        return "HTTP";
    }

    /**
     * 端口已监听后装载扩展 jar，并按配置间隔周期热扫。
     *
     * <p>与交易组的 mtime + SHA-256 同口径，但没有独立的「热加载已启动」日志行——
     * e2e 探针要等的话等 {@code 扩展服务化层已启用}（Starter 里打的那条）。
     */
    /** 关闭扩展扫描定时器（基类只关 Netty 资源）。 */
    @Override
    public void shutdown() {
        if (scanTimer != null) {
            scanTimer.shutdownNow();
        }
        super.shutdown();
    }

    @Override
    protected void onServerReady() {
        if (extensionLoader == null) {
            return;
        }
        int scanInterval = scanIntervalSeconds;
        log.info("onServerReady 被调用，extensionLoader={} scanInterval={}s",
            extensionLoader == null ? "null" : "已建", scanInterval);
        try {
            extensionLoader.scanAll();
        } catch (Throwable t) {
            log.error("扩展首次装载抛出（本轮不上线，下轮热扫继续）", t);
        }
        log.info("扩展首次装载完成：loaded={} discovery={}",
            extensionLoader.loaded().keySet(), extensionLoader.discovery().keySet());
        if (scanInterval > 0) {
            scanTimer.scheduleWithFixedDelay(extensionLoader::scanAll,
                scanInterval, scanInterval, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        // HTTP 编解码
        pipeline.addLast("decoder", new HttpRequestDecoder());
        pipeline.addLast("encoder", new HttpResponseEncoder());
        // Expect: 100-continue：大 POST（curl >1KB 默认加、部分 Java 客户端）会先发头等 100，
        // 无此处理器则聚合器静默等 body、永不回 100 → 客户端白等超时。
        pipeline.addLast("expect", new HttpServerExpectContinueHandler());
        // 聚合 FullHttpRequest（自动处理分块传输）
        pipeline.addLast("aggregator", new HttpObjectAggregator(maxContentLength));
        // 扩展服务化层（jar → HTTP/JSON 零配置）：放在业务 handler **之前**，
        // 只认 /__api 与 /<类>/<方法> 两类路径，其它一律放行，故不影响交易路由。
        // 未启用时（extensionLoader == null）不加这个 handler，管道与原先逐字节相同。
        if (extensionLoader != null) {
            pipeline.addLast("extensions", new ExtensionHttpHandler(
                extensionLoader, scriptExecutor, metrics));
        }
        // 业务处理器（脚本异步执行）
        pipeline.addLast("handler", new HttpServerHandler(
            scriptEngine, scriptExecutor, metrics, responseDelayMs, responseDelayJitterMs));
    }
}
