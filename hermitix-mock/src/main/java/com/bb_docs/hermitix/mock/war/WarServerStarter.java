package com.bb_docs.hermitix.mock.server.war;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.base.NullScriptEngine;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * war Server 启动器：加载 wars/ 目录下的第三方 war 包作为挡板运行。
 *
 * <p>每个 war 由内嵌 Tomcat（类库方式）挂载为独立端口的应用（ROOT context），
 * war 应用自身即挡板应答——对端系统交付的旧版/演示包直接当挡板跑。
 *
 * <p>配置来自 application-warServer.yaml：
 * <ul>
 *   <li>{@code hermitix.warServer.warsDir} — war 包目录（默认 wars）</li>
 *   <li>{@code hermitix.warServer.basePort} — 未配置端口时的起始端口（默认 18000）</li>
 *   <li>{@code hermitix.warServer.ports.{warName}} — 指定 war 的端口</li>
 *   <li>{@code hermitix.warServer.scanIntervalSeconds} — 热加载扫描间隔（默认 5）</li>
 * </ul>
 */
public class WarServerStarter extends AbstractServerStarter {

    private final EmbeddedWarRunner warRunner;
    private final ScheduledExecutorService reloadScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "war-reload");
        t.setDaemon(true);
        return t;
    });

    public WarServerStarter() {
        String warsDir = config.getString("hermitix.warServer.warsDir", "wars");
        int basePort = config.getInt("hermitix.warServer.basePort", 18000);
        var configuredPorts = config.getMap("hermitix.warServer.ports");
        // ports 配置键为 war 名，值为端口
        Map<String, Integer> portMap = new HashMap<>();
        configuredPorts.forEach((warName, port) -> {
            if (port instanceof Number n) {
                portMap.put(warName, n.intValue());
            } else {
                try {
                    portMap.put(warName, Integer.parseInt(String.valueOf(port)));
                } catch (NumberFormatException ignored) {
                }
            }
        });
        this.warRunner = new EmbeddedWarRunner(Path.of(warsDir), basePort, portMap);
    }

    @Override
    protected String profileKey() {
        return "warServer";
    }

    @Override
    protected String serverName() {
        return "WAR";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        // war 模式无 Groovy 交易：空引擎满足基类契约，不加载任何协议引擎
        return new NullScriptEngine(scriptDir);
    }

    @Override
    protected Runnable createBootstrap() {
        long scanInterval = config.getInt("hermitix.warServer.scanIntervalSeconds", 5);
        return () -> {
            try {
                warRunner.deployAll();
                if (scanInterval > 0) {
                    reloadScheduler.scheduleAtFixedRate(warRunner::reloadChanged,
                        scanInterval, scanInterval, TimeUnit.SECONDS);
                    log.info("war 热加载已启动（间隔 {}s）", scanInterval);
                }
                Thread.currentThread().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.info("WAR 服务主线程中断");
            } catch (Exception e) {
                log.error("WAR 服务运行异常", e);
            }
        };
    }

    @Override
    protected void shutdown() {
        reloadScheduler.shutdownNow();
        warRunner.stopAll();
        // 引擎由基类 stop() 释放
    }

    /** 运行中的 war 状态（观测用；含手动停止的 war）。 */
    public List<Map<String, Object>> warStates() {
        return warRunner.warStates();
    }

    /** 手动停止单个 war（热扫描不再自动拉起，直到 {@link #startWar}；对齐 TCP 端口管理，W-3）。 */
    public void stopWar(String name) {
        warRunner.stopWar(name);
    }

    /** 手动启动指定 war（复用手动停止前的端口）。 */
    public void startWar(String name) {
        warRunner.startWar(name);
    }
}