package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.PlatformVersion;
import com.bb_docs.hermitix.mock.server.config.ConfigLoader;
import com.bb_docs.hermitix.mock.server.metrics.MetricsHttpServer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 服务启动器抽象基类。
 *
 * <p>封装协议服务的通用生命周期：加载配置、在独立线程异步启动 bootstrap、
 * 以及优雅停止。子类需实现：
 * <ul>
 *   <li>{@link #createScriptEngine()} 创建协议专用的脚本引擎（**不用脚本引擎的模式可返回 null**）</li>
 *   <li>{@link #createBootstrap()} 创建对应的协议 bootstrap</li>
 *   <li>{@link #configProfile()} 指定配置 profile</li>
 * </ul>
 */
public abstract class AbstractServerStarter {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    protected final AbstractGroovyScriptEngine scriptEngine;
    /** 监控指标注册表（进程级）：按 (组, 交易) 记数，经 /metrics 端点暴露（见 {@link Metrics}）。 */
    protected final Metrics metrics;
    /** 监控 HTTP 端点（`hermitix.metrics.enabled=false` 时为 null）。 */
    private final MetricsHttpServer metricsServer;
    protected final ConfigLoader config;
    protected final String scriptDir;
    protected volatile boolean running = false;

    /** 共享 boss/worker 事件循环组与脚本业务线程池：仅 Netty 协议（http/mq/tcp）经
     *  {@link #initNettyResources} 创建；无 Netty 的模式（job/war）保持 null，相关清理为空操作。 */
    protected EventLoopGroup bossGroup;
    protected EventLoopGroup workerGroup;
    protected ScriptExecutor scriptExecutor;
    /** 池参数**热调整**定时器（daemon）：与热扫描**同间隔**重读配置，不新增节拍（《平台公共/06》§2.1）。 */
    private java.util.concurrent.ScheduledExecutorService poolTuner;
    /** 建池时的队列容量：**不可热改**，配置变了只告警（《06》§5-1）。 */
    private int scriptQueueCapacity = -1;

    protected AbstractServerStarter() {
        String profile = configProfile();
        this.config = new ConfigLoader(profile);
        // 组件标识注入日志上下文（logback [MODE] 列）——进程级系统属性，不用 MDC。
        System.setProperty("hermitix.log.mode", profile);
        String scriptDir = config.getString("hermitix." + profileKey() + ".scriptDir", "");
        if (scriptDir.isEmpty()) {
            scriptDir = System.getenv("HERMITIX_SCRIPT_DIR");
        }
        if (scriptDir == null || scriptDir.isEmpty()) {
            scriptDir = defaultScriptDir();
        }
        this.scriptDir = scriptDir;
        this.scriptEngine = createScriptEngine();
        // **允许没有脚本引擎**：个别模式不用挡板脚本（返回 null）→ 不建、不扫、不起热加载。
        // 挡板各协议模式（http/tcp/mq/job）必须返回非 null。
        int scanInterval = 0;
        if (this.scriptEngine != null) {
            scanInterval = config.getInt("hermitix." + profileKey() + ".scanIntervalSeconds", 5);
            this.scriptEngine.setHotReloadEnabled(scanInterval > 0);
            if (scanInterval > 0) {
                this.scriptEngine.setScanIntervalSeconds(scanInterval);
            }
            // 脚本静态校验模式：strict（默认，不合规拒绝加载）/ warn（仅告警放行）/ off
            // 先取本协议专属键，回退到通用键 hermitix.scriptValidation，再回退默认 strict
            String validation = config.getString("hermitix." + profileKey() + ".scriptValidation",
                config.getString("hermitix.scriptValidation", "strict"));
            this.scriptEngine.setScriptValidationMode(ScriptValidator.Mode.fromConfig(validation));
            // 组级会话 TTL（M04，秒，<=0 = 不过期）：登录态/OTP 等多步场景的会话保留时长
            long sessionTtl = config.getInt("hermitix." + profileKey() + ".sessionTtlSeconds", 1800);
            this.scriptEngine.setSessionTtlSeconds(sessionTtl);
            // 文件存取根（M01）：批量文件场景（JOB 调度 + 脚本 request.files）；路径限定在该根内
            this.scriptEngine.setFileRoot(config.getString("hermitix.fileRoot", "files"));
            log.info("======== [{}] Hermitix 组件启动 | 脚本目录: {} | 热加载: {}s | 脚本校验: {} ========",
                profile, scriptDir, scanInterval > 0 ? scanInterval : "关闭",
                this.scriptEngine.scriptValidationName());
        } else {
            log.info("======== [{}] Hermitix 组件启动（本模式不使用脚本引擎）========", profile);
        }
        // 监控指标（进程级）：mode + instance 标签；/metrics 端点默认开启（独立端口）
        this.metrics = new Metrics(profile, resolveInstanceName(), PlatformVersion.VALUE);
        // 交易组被卸载（zip 删除/替换）时遗忘其指标序列——否则 /metrics 永久残留僵尸序列
        if (this.scriptEngine != null) {
            this.scriptEngine.setMetrics(this.metrics);
        }
        // 绑定地址：hermitix.metrics.bind（空 = 通配 0.0.0.0，与历史行为一致）。
        // 显式填 127.0.0.1 则只听本机（容器/K8s 里 Prometheus 就抓不到，见《04》§3.5）。
        this.metricsServer = config.getBoolean("hermitix.metrics.enabled", true)
            ? new MetricsHttpServer(config.getInt("hermitix.metrics.port", 19999), metrics,
                config.getString("hermitix.metrics.bind", ""))
            : null;
    }

    /** 监控 instance 标签取值：环境变量 {@code HERMITIX_INSTANCE} → 配置 {@code hermitix.metrics.instance} → 主机名。 */
    private String resolveInstanceName() {
        String inst = System.getenv("HERMITIX_INSTANCE");
        if (inst == null || inst.isBlank()) {
            inst = config.getString("hermitix.metrics.instance", "");
        }
        if (inst != null && !inst.isBlank()) {
            return inst;
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * 配置 profile 名称（如 httpServer、tcpServer），用于加载 application-{profile}.yaml。
     *
     * <p><b>默认等于 {@link #profileKey()}</b>——六种协议的 profile 名与前缀键恒相同
     * （实测全部一致），故子类无需各自重复实现，只实现 {@code profileKey} 即可。
     */
    protected String configProfile() {
        return profileKey();
    }

    /**
     * 重新加载配置——含**运行目录下的覆盖文件**。
     *
     * <p>{@link #config} 是启动时加载的快照；运行目录下若有同名覆盖文件（优先级更高），
     * 本方法取一份**新的**配置以立刻看到刚写入的值，而不是复用 {@link #config}。
     */
    protected ConfigLoader reloadConfig() {
        return new ConfigLoader(configProfile());
    }

    /** 配置前缀键（如 httpServer、tcpServer）。各协议**必填**，其余标识多由其派生。 */
    protected abstract String profileKey();

    /**
     * 默认脚本目录。
     *
     * <p><b>默认为 {@code scripts/<profileKey>}</b>——六种协议的脚本目录名恒等于 profile 名
     * （实测全部一致），故子类无需各自重复实现。
     */
    protected String defaultScriptDir() {
        return "scripts/" + profileKey();
    }

    /**
     * 创建协议专用的脚本引擎（HttpGroovyScriptEngine / TcpGroovyScriptEngine）。
     *
     * <p>**允许返回 null**：不用挡板脚本的模式返回 null 即不建、不扫、不起热加载。
     */
    protected abstract AbstractGroovyScriptEngine createScriptEngine();

    /** 本启动器持有的脚本引擎（供生命周期巡检等组件触发重扫）；**可能为 null**（该模式不用引擎）。 */
    public AbstractGroovyScriptEngine scriptEngine() {
        return scriptEngine;
    }

    /**
     * 本协议的单实例 Netty bootstrap（若适用）。
     *
     * <p>单实例协议（HTTP/MQ/PROXY）在构造器里赋值即可复用下面的默认
     * {@link #createBootstrap()} / {@link #shutdown()}；多实例或非 Netty 的协议
     * （TCP 多端口 / WAR / JOB）不设此字段，改为**覆盖**这两个方法。
     */
    protected AbstractNettyServerBootstrap<?> bootstrap;

    /**
     * 创建对应的协议 bootstrap（HttpServerBootstrap / TcpServerBootstrap 等）。
     *
     * <p>默认实现：包一层"启动 {@link #bootstrap} 并处理中断"。单实例协议无需覆盖；
     * 多实例/非 Netty 协议（TCP/WAR/JOB）覆盖本方法。未设 bootstrap 又未覆盖 → 快速失败。
     */
    protected Runnable createBootstrap() {
        if (bootstrap == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                + " 既未设置 bootstrap 字段，也未覆盖 createBootstrap()");
        }
        return () -> {
            try {
                bootstrap.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    /** 异步启动服务：在独立线程运行 bootstrap，避免阻塞主线程。 */
    public void start() {
        if (running) {
            return;
        }
        running = true;

        if (metricsServer != null) {
            try {
                metricsServer.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("监控端点启动失败", e);
            } catch (Exception e) {
                log.error("监控端点启动失败", e);
            }
        }

        Thread thread = new Thread(() -> {
            try {
                createBootstrap().run();
            } catch (Exception e) {
                log.error("服务启动失败", e);
            }
        }, serverName() + "-main");
        thread.setDaemon(false);
        thread.start();
        startPoolTuning();
        log.info("{} Server 启动中", serverName());
    }

    /** 停止服务：先由子类释放自有资源（端口/调度器/连接等），再关闭 Netty 资源与脚本引擎。 */
    public void stop() {
        running = false;
        shutdown();
        if (metricsServer != null) {
            metricsServer.stop();
        }
        shutdownNettyResources();
        if (scriptEngine != null) {
            // close 内含 stopHotReload 与组类加载器释放，故此处不再单独调 stopHotReload
            scriptEngine.close();
        }
    }

    /**
     * 停止 bootstrap。
     *
     * <p>默认实现：关 {@link #bootstrap}（单实例协议无需覆盖）；多实例/非 Netty 协议
     * （TCP/WAR/JOB）覆盖本方法自行收尾。
     */
    protected void shutdown() {
        if (bootstrap != null) {
            bootstrap.shutdown();
        }
    }

    /**
     * 创建 Netty 协议共用的运行资源：共享 boss/worker 事件循环组 + 脚本业务线程池。
     *
     * <p>线程数读 {@code hermitix.<profileKey>.scriptThreads}（默认 {@code max(4, 核数/2)}）、
     * 队列容量 {@code scriptQueueCapacity}（默认 1000）、超时 {@code scriptTimeoutMs}（默认 30s）。
     * 仅 http/mq/tcp 调用；job/war 无 Netty 资源，不调用即可。
     */
    protected void initNettyResources(int bossThreads, int workerThreads) {
        this.bossGroup = new NioEventLoopGroup(bossThreads,
            new DefaultThreadFactory(serverName() + "-boss"));
        this.workerGroup = new NioEventLoopGroup(workerThreads,
            new DefaultThreadFactory(serverName() + "-worker"));
        int scriptThreads = config.getInt("hermitix." + profileKey() + ".scriptThreads",
            Math.max(4, Runtime.getRuntime().availableProcessors() / 2));
        int queueCapacity = config.getInt("hermitix." + profileKey() + ".scriptQueueCapacity", 1000);
        long timeoutMs = (long) config.getInt("hermitix." + profileKey() + ".scriptTimeoutMs", 30000);
        this.scriptQueueCapacity = queueCapacity;
        this.scriptExecutor = new ScriptExecutor(scriptThreads, queueCapacity, timeoutMs);
        // 池三件套指标（《06》§4）：调完池参数能在 /metrics 立刻看见。
        // 在建池处绑定（构造器早期 metrics 已建好，但池要等子类构造器才建）。
        this.metrics.setScriptPool(this.scriptExecutor);
    }

    /**
     * 启动**池参数热调整**（《平台公共/06-运行期线程池调整》§2.1）：与热扫描同间隔重读配置，
     * 线程数/超时有变即 {@link ScriptExecutor#applyLimits} 生效（**不重启**）；队列容量变更只告警（需重启）。
     *
     * <p>无脚本池的模式（未调 {@code initNettyResources}）、或 {@code scanIntervalSeconds<=0}（关扫描）→ 不启。
     */
    private void startPoolTuning() {
        if (scriptExecutor == null || poolTuner != null) {
            return;
        }
        int secs = config.getInt("hermitix." + profileKey() + ".scanIntervalSeconds", 5);
        if (secs <= 0) {
            return;
        }
        poolTuner = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, serverName() + "-pool-tuner");
            t.setDaemon(true);
            return t;
        });
        poolTuner.scheduleWithFixedDelay(this::tunePoolOnce, secs, secs, TimeUnit.SECONDS);
    }

    /** 一轮热调整：重读配置（含运行目录覆盖）→ 应用线程数/超时；队列容量变了只告警。 */
    private void tunePoolOnce() {
        try {
            ConfigLoader fresh = reloadConfig();
            if (fresh == null) {
                return;
            }
            String p = "hermitix." + profileKey() + ".";
            int threads = fresh.getInt(p + "scriptThreads",
                Math.max(4, Runtime.getRuntime().availableProcessors() / 2));
            long timeoutMs = (long) fresh.getInt(p + "scriptTimeoutMs", 30000);
            int queue = fresh.getInt(p + "scriptQueueCapacity", scriptQueueCapacity);
            if (queue != scriptQueueCapacity) {
                log.warn("scriptQueueCapacity {} → {}：**队列容量不支持运行期更换**（需重启才生效，见《06》§5-1）",
                    scriptQueueCapacity, queue);
            }
            scriptExecutor.applyLimits(threads, timeoutMs);
        } catch (Throwable t) {
            // 热调整失败绝不影响服务：告警后下轮再试
            log.warn("池参数热调整失败（忽略本轮）: {}", t.toString());
        }
    }

    /** 优雅关闭事件循环组与脚本线程池（无 Netty 资源的模式为空操作）。 */
    protected void shutdownNettyResources() {
        if (poolTuner != null) {
            poolTuner.shutdownNow();
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS);
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS);
            workerGroup = null;
        }
        if (scriptExecutor != null) {
            scriptExecutor.shutdown();
            scriptExecutor = null;
        }
    }

    /** 端口观测（自报端口的协议实现；无端口概念的模块返回空）。 */
    public List<Map<String, Object>> portStates() {
        return List.of();
    }

    /** 端口级启停（无端口概念的模块为空操作）。 */
    public void stopPort(int port) {
    }

    public void startPort(int port) {
    }

    /** 服务名称（用于日志与线程名，如 HTTP/TCP）。 */
    protected abstract String serverName();
}
