package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;

import java.util.Map;

/**
 * 代理挡板启动器：单实例 HTTP 正向代理（客户端 → 挡板 → 上游）。
 *
 * <p>脚本经 {@link com.bb_docs.hermitix.mock.server.base.ScriptExecutor} 异步执行，
 * 与其它协议同一套线程模型。链路三段，**转发与记录由 Java 侧保证**（详见
 * 《挡板运行时/06-代理挡板》§3）：
 * <ul>
 *   <li><b>拦截</b>（转发前，可选）：脚本可指定下游 / 加出站头 / 短路自答；</li>
 *   <li><b>转发 + 记录</b>：Java 侧负责，不依赖脚本成败；</li>
 *   <li><b>观测</b>（转发后）：脚本读上游响应、改写客户端响应。</li>
 * </ul>
 */
public class ProxyServerStarter extends AbstractServerStarter {

    private final int port;

    public ProxyServerStarter() {
        this(null);
    }

    /** @param portOverride 监听端口覆盖；null 用配置 {@code hermitix.proxyServer.port}。 */
    public ProxyServerStarter(Integer portOverride) {
        int port = portOverride != null ? portOverride
            : config.getInt("hermitix.proxyServer.port", 11100);
        this.port = port;
        int bossThreads = config.getInt("hermitix.proxyServer.bossThreads", 2);
        int workerThreads = config.getInt("hermitix.proxyServer.workerThreads", 8);
        int maxContentLength = config.getInt("hermitix.proxyServer.maxContentLength", 10485760);
        // 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）——延时回写给客户端（模拟慢上游）。
        int responseDelayMs = config.getInt("hermitix.proxyServer.responseDelayMs", 0);
        int responseDelayJitterMs = config.getInt("hermitix.proxyServer.responseDelayJitterMs", 0);
        if (responseDelayMs > 0 || responseDelayJitterMs > 0) {
            log.info("全局响应延时已启用：基准 {}ms + 抖动 [0, {}]ms", responseDelayMs, responseDelayJitterMs);
        }

        initNettyResources(bossThreads, workerThreads);

        this.bootstrap = new ProxyServerBootstrap(port, (ProxyGroovyScriptEngine) scriptEngine,
            bossGroup, workerGroup, maxContentLength, scriptExecutor, metrics,
            responseDelayMs, responseDelayJitterMs);
        applyGlobalDefaults();
    }

    @Override
    protected String profileKey() {
        return "proxyServer";
    }

    @Override
    protected String serverName() {
        return "PROXY";
    }

    public int port() {
        return port;
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return new ProxyGroovyScriptEngine(scriptDir);
    }


    /**
     * 把 yaml 的全局默认叠加到引擎：未配 upstream 的交易用默认上游，
     * 记录容量/保留用全局默认（handler 侧负责目录缺省）。
     *
     * <p>只做"填缺省"，不覆盖交易级显式配置。
     */
    private void applyGlobalDefaults() {
        ProxyGroovyScriptEngine engine = (ProxyGroovyScriptEngine) scriptEngine;
        Map<String, Object> up = config.getMap("hermitix.proxyServer.defaultUpstream");
        if (up != null && !up.isEmpty()) {
            engine.setDefaultUpstream(ProxyGroovyScriptEngine.parseUpstream(up));
        }
        engine.setDefaultRecordEnabled(config.getBoolean("hermitix.proxyServer.record.enabled", true));
        engine.setDefaultRecordLimits(
            config.getInt("hermitix.proxyServer.record.maxFileBytes",
                (int) ProxyGroovyScriptEngine.DEFAULT_MAX_FILE_BYTES),
            config.getInt("hermitix.proxyServer.record.maxHistoryDays",
                ProxyGroovyScriptEngine.DEFAULT_MAX_HISTORY_DAYS));
    }
}
