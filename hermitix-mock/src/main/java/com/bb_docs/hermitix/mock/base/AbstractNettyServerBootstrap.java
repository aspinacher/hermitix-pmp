package com.bb_docs.hermitix.mock.server.base;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.logging.LogLevel;
import io.netty.handler.logging.LoggingHandler;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;

/**
 * Netty Server 抽象基类，封装 HTTP/TCP 共用的启动与关闭生命周期。
 *
 * <p>线程模型：boss/worker 事件循环组由外部注入（如 Starter 创建并供多个端口/实例共享），
 * 本类不创建也不关闭线程组，仅负责绑定端口、配置管道与优雅关闭通道。
 *
 * <p>子类只需实现 {@link #configurePipeline(ChannelPipeline)} 配置协议管道。
 *
 * @param <E> 脚本引擎类型（HttpGroovyScriptEngine / TcpGroovyScriptEngine）；
 *            不用脚本引擎的模式可为 null，此时跳过启动/停止热加载
 */
public abstract class AbstractNettyServerBootstrap<E extends AbstractGroovyScriptEngine> {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    protected final int port;
    protected final E scriptEngine;
    /** 共享 boss 事件循环组（生命周期由注入方管理）。 */
    protected final EventLoopGroup bossGroup;
    /** 共享 worker 事件循环组（生命周期由注入方管理）。 */
    protected final EventLoopGroup workerGroup;
    /** 读空闲回收秒数（生产护栏）：无数据到达超时即关连接；0 = 关闭检测。 */
    protected final int idleSeconds;
    /** 空闲超时的统一处理器：收到读空闲事件即关闭连接并记日志（对全部协议生效）。 */
    protected final IdleKiller idleKiller = new IdleKiller();

    private Channel serverChannel;
    private volatile boolean started = false;
    /** 关停请求标记：即便 bind 尚在途中（started 仍 false），也让 start() 之后**自我关闭**，
     *  避免「停止时 bind 未完成 → 关闭落空 → 留下无人引用的孤儿监听 socket」（端口再也起不来）。 */
    private volatile boolean stopRequested = false;
    /** 是否由本 bootstrap 管理脚本引擎的热加载生命周期。**默认 true**（单实例模式）；
     *  多端口**共享**同一引擎的模式（TCP）须置 false，改由 Starter 统一管理——
     *  否则任一端口拆除都会把共享的扫描调度器关死，热加载永久失效。 */
    protected boolean manageEngineHotReload = true;

    protected AbstractNettyServerBootstrap(int port, E scriptEngine,
                                            EventLoopGroup bossGroup, EventLoopGroup workerGroup) {
        this(port, scriptEngine, bossGroup, workerGroup, 300);
    }

    /** 带读空闲秒数的构造（生产部署用）：idleSeconds=0 表示不检测（兼容旧的纯长连接场景）。 */
    protected AbstractNettyServerBootstrap(int port, E scriptEngine,
                                            EventLoopGroup bossGroup, EventLoopGroup workerGroup,
                                            int idleSeconds) {
        this.port = port;
        this.scriptEngine = scriptEngine;
        this.bossGroup = bossGroup;
        this.workerGroup = workerGroup;
        this.idleSeconds = idleSeconds;
    }

    /** 空闲事件处理器：读空闲（对端长时间不发数据）即关闭连接。
     *  用 {@link io.netty.channel.ChannelInboundHandlerAdapter} 而非 SimpleChannelInboundHandler——
     *  后者 channelRead0 后会自动 release 消息，透传场景下造成 double-release（曾让全部
     *  TCP 回显变 null）；Adapter 的 channelRead 原样转发引用计数零影响。
     *  {@code @Sharable} 必须：同一 bootstrap 实例的**所有连接**共用这一个 handler，
     *  不加则第二个连接注册时 Netty 直接抛异常断连（MQ 发布订阅双连接曾全灭）。 */
    @io.netty.channel.ChannelHandler.Sharable
    protected final class IdleKiller extends io.netty.channel.ChannelInboundHandlerAdapter {
        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
            if (evt instanceof IdleStateEvent e && e.state() == IdleState.READER_IDLE) {
                log.info("连接 {} 读空闲超 {} 秒，关闭（防慢/僵尸连接占用 worker）",
                    ctx.channel().remoteAddress(), idleSeconds);
                ctx.close();
            }
        }
    }

    /**
     * 配置新连接的管道（HTTP 编解码、TCP 编解码与路由等）。
     */
    protected abstract void configurePipeline(ChannelPipeline pipeline);

    /** 启动服务器，绑定端口并阻塞等待关闭。 */
    public void start() throws InterruptedException {
        if (started) {
            log.warn("Server 已在端口 {} 启动", port);
            return;
        }

        ServerBootstrap bootstrap = new ServerBootstrap();
        bootstrap.group(bossGroup, workerGroup)
            .channel(NioServerSocketChannel.class)
            .option(ChannelOption.SO_BACKLOG, 1024)
            .option(ChannelOption.SO_REUSEADDR, true)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childOption(ChannelOption.SO_KEEPALIVE, true)
            .childOption(ChannelOption.SO_RCVBUF, 65536)
            .childOption(ChannelOption.SO_SNDBUF, 65536)
            // 连接级日志降到 DEBUG：LoggingHandler 挂在**父（监听）通道**上，会对**每个 accept**
            // 打一条日志——高 TPS / 短连接场景下是热点（尤其 console appender immediateFlush）。
            .handler(new LoggingHandler(LogLevel.DEBUG))
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel ch) {
                    ChannelPipeline p = ch.pipeline();
                    // 读空闲检测（生产护栏）：无数据到达超过 idleSeconds 即关连接——
                    // 防慢连接/僵尸连接无限占用 worker 线程。默认 300s（银行长连接保守值，
                    // 正常心跳/请求频率远高于此）；0 关闭检测。MQ 的 CONNECT 后长空闲也会被回收
                    //（STOMP 1.2 无心跳协商的客户端应自行实现应用层心跳）。
                    if (idleSeconds > 0) {
                        p.addLast("idle", new IdleStateHandler(idleSeconds, 0, 0));
                        p.addLast("idle-killer", idleKiller);
                    }
                    configurePipeline(p);
                }
            });

        serverChannel = bootstrap.bind(new InetSocketAddress(port)).sync().channel();
        started = true;

        // 启动途中已被要求停止（stopPort 先于 bind 完成）→ 立刻关掉这条刚建立的监听，避免孤儿 socket
        if (stopRequested) {
            log.info("{} Server 启动期间已被要求停止，关闭端口 {} 的监听", serverName(), port);
            serverChannel.close();
            return;
        }

        log.info("{} Server 已启动，端口: {} (共享线程池)", serverName(), port);

        // 启动脚本热加载（无引擎的模式跳过；多端口共享引擎时由 Starter 统一启动）
        if (scriptEngine != null && manageEngineHotReload) {
            scriptEngine.startHotReload();
        }

        // 协议自有的「就绪后还要做的事」钩子：端口已 listen、脚本热加载已启动，
        // 子类可在此做首次装载并入周期调度（如 httpServer 的扩展服务化层）。
        // 必须在端口 listen **之后**——否则客户端会在装载完成前打到空路由上。
        onServerReady();

        // 等待关闭
        serverChannel.closeFuture().sync();
    }

    /**
     * 端口已监听、脚本热加载已启动后的钩子。默认无操作。
     *
     * <p>抛异常会被 {@code start()} 的外层 catch 记成「服务启动失败」——
     * 故实现方应自行兜底，别让附属功能搞垮主服务。
     */
    protected void onServerReady() {
    }

    /** 优雅关闭服务器（仅关闭通道，线程组由注入方统一关闭）。 */
    public void shutdown() {
        // 先落关停标记：即使 bind 尚在途中（started 仍 false）也让 start() 之后自我关闭
        stopRequested = true;
        if (!started) return;

        log.info("正在关闭 {} Server，端口: {}", serverName(), port);
        started = false;

        if (scriptEngine != null && manageEngineHotReload) {
            scriptEngine.stopHotReload();
        }

        if (serverChannel != null) {
            // **确定性释放**：close() 是异步的——不等待就让「已停止」落日志，监听套接字可能
            // 仍登记在案，下一轮同端口 bind 立刻撞 Address already in use（Netty 4.2 + JDK25
            // 时序变化后，4.1 时代的侥幸不再成立；对生产「快速重启」同样是硬要求：停了就必须
            // 真的让出端口）。见 adr/D6。
            serverChannel.close().syncUninterruptibly();
            serverChannel = null;
        }
        log.info("{} Server 已停止", serverName());
    }

    /** 服务器名称（用于日志与线程名，如 HTTP/TCP）。 */
    protected abstract String serverName();

    public boolean isStarted() {
        return started;
    }

    public int getPort() {
        return port;
    }

    /** 共享 boss 事件循环组（只读访问，便于观测与测试验证）。 */
    public EventLoopGroup getBossGroup() {
        return bossGroup;
    }

    /** 共享 worker 事件循环组（只读访问，便于观测与测试验证）。 */
    public EventLoopGroup getWorkerGroup() {
        return workerGroup;
    }
}