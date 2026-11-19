package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;

/**
 * MQ Server（STOMP）启动器。
 * 继承 {@link AbstractServerStarter}，创建并管理 MqServerBootstrap 的
 * boss/worker 共享线程组（单实例服务，线程组由基类持有并在 stop 时关闭）。
 *
 * <p>配置来自 application-mqServer.yaml：
 * <ul>
 *   <li>{@code hermitix.mqServer.port} — STOMP 监听端口（默认 16161。刻意避开传统 61613：
 *       它落在 Windows 49152-65535 动态源端口区间，会被出站连接随机占用导致 bind 失败，
 *       见《平台公共/01》§5）</li>
 * </ul>
 */
public class MqServerStarter extends AbstractServerStarter {


    public MqServerStarter() {
        int port = config.getInt("hermitix.mqServer.port", 16161);
        int bossThreads = config.getInt("hermitix.mqServer.bossThreads", 1);
        int workerThreads = config.getInt("hermitix.mqServer.workerThreads", 4);
        int responseDelayMs = config.getInt("hermitix.mqServer.responseDelayMs", 0);
        int responseDelayJitterMs = config.getInt("hermitix.mqServer.responseDelayJitterMs", 0);
        if (responseDelayMs > 0 || responseDelayJitterMs > 0) {
            log.info("全局响应延时已启用：基准 {}ms + 抖动 [0, {}]ms", responseDelayMs, responseDelayJitterMs);
        }

        initNettyResources(bossThreads, workerThreads);

        this.bootstrap = new MqServerBootstrap(port,
            (MqGroovyScriptEngine) scriptEngine, bossGroup, workerGroup, scriptExecutor, metrics,
            responseDelayMs, responseDelayJitterMs);
    }

    @Override
    protected String profileKey() {
        return "mqServer";
    }

    @Override
    protected String serverName() {
        return "MQ";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return new MqGroovyScriptEngine(scriptDir);
    }

}