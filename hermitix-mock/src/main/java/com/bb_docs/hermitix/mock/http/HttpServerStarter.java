package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.extensions.ExtensionLoader;

import java.nio.file.Path;

/**
 * HTTP Server 启动器。
 * 继承 {@link AbstractServerStarter}，创建并管理 HttpServerBootstrap 的
 * boss/worker 共享线程组（单实例服务，线程组由基类持有并在 stop 时关闭）。
 *
 * <p>脚本经 {@link com.bb_docs.hermitix.mock.server.base.ScriptExecutor} 在业务线程池异步执行
 * （scriptThreads/scriptQueueCapacity/scriptTimeoutMs 可配）。
 */
public class HttpServerStarter extends AbstractServerStarter {

    /** 实际监听端口（日志/观测用）。 */
    private final int port;

    public HttpServerStarter() {
        this(null);
    }

    /**
     * @param portOverride 监听端口覆盖；{@code null} 用配置（{@code hermitix.httpServer.port}）。
     *                     启动时可经此传入（如由父进程 / 编排器指定端口）。
     */
    public HttpServerStarter(Integer portOverride) {
        // 配置从 application-httpServer.yaml 加载
        int port = portOverride != null ? portOverride
            : config.getInt("hermitix.httpServer.port", 11000);
        this.port = port;
        int bossThreads = config.getInt("hermitix.httpServer.bossThreads", 2);
        int workerThreads = config.getInt("hermitix.httpServer.workerThreads", 8);
        int maxContentLength = config.getInt("hermitix.httpServer.maxContentLength", 10485760);

        // 共享线程组 + 脚本业务线程池（异步执行，卸载事件线程）
        initNettyResources(bossThreads, workerThreads);

        // 扩展服务化层（jar → HTTP/JSON 零配置）：**默认关闭**，配置开了才建 loader 并
        // 挂进管道。没开时不创建 loader ⇒ 管道与原先逐字节相同，行为零变化。
        ExtensionLoader extensionLoader = null;
        if (config.getBoolean("hermitix.httpServer.extensionsEnabled", false)) {
            try {
                Path extDir = Path.of(scriptDir).resolve("extensions");
                extensionLoader = new ExtensionLoader(extDir);
                log.info("扩展服务化层已启用: {}", extDir);
            } catch (Exception e) {
                // 目录建不起来（权限/路径是文件）不该让整个 HTTP 挡板起不来：只告警，
                // 扩展功能不启用，交易路由照常服务。
                log.error("扩展服务化层启用失败（HTTP 挡板继续以原有功能启动）", e);
            }
        }

        int extScanInterval = config.getInt(
            "hermitix.httpServer.extensionsScanIntervalSeconds", 5);
        // 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）。jitter=0 → 固定；>0 → [base, base+jitter] 随机。
        // 交易级声明式 delayMs（>0）优先于此。可经 -Dhermitix.httpServer.responseDelayMs=… 运行期指定（便于压测扫档）。
        int responseDelayMs = config.getInt("hermitix.httpServer.responseDelayMs", 0);
        int responseDelayJitterMs = config.getInt("hermitix.httpServer.responseDelayJitterMs", 0);
        if (responseDelayMs > 0 || responseDelayJitterMs > 0) {
            log.info("全局响应延时已启用：基准 {}ms + 抖动 [0, {}]ms（交易级 delayMs 优先）",
                responseDelayMs, responseDelayJitterMs);
        }
        this.bootstrap = new HttpServerBootstrap(port, (HttpGroovyScriptEngine) scriptEngine,
            bossGroup, workerGroup, maxContentLength, scriptExecutor, metrics,
            extensionLoader, extScanInterval, responseDelayMs, responseDelayJitterMs);
    }

    @Override
    protected String profileKey() {
        return "httpServer";
    }

    @Override
    protected String serverName() {
        return "HTTP";
    }

    /** 实际监听端口。 */
    public int port() {
        return port;
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return new HttpGroovyScriptEngine(scriptDir);
    }

}