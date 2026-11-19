package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.EndpointListener;
import com.bb_docs.hermitix.mock.server.base.GroupEndpoint;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TCP Server 启动器。
 * 继承 {@link AbstractServerStarter}，管理多端口 TCP 服务（每组一个端口）。
 * 实现 EndpointListener，动态响应 transaction.yaml 中端口/编解码器配置的变更。
 *
 * <p>线程模型：所有端口共用一套共享 boss/worker 事件循环组，
 * 由基类创建并在 stop 时统一关闭。
 *
 * <p>编解码器为交易组维度配置（transaction.yaml 的 codec.type/codec.config），
 * 每个端口按所属组独立构建编解码管道。
 */
public class TcpServerStarter extends AbstractServerStarter implements EndpointListener {

    private final Map<Integer, TcpServerBootstrap> portBootstraps = new ConcurrentHashMap<>();

    // 共享配置（编解码器与路由配置不再是全局——codec 下沉到组维度）
    private final String routeStrategy;
    private final Map<String, Object> routeConfig;
    /** 全局默认报文上限（字节）：组 codec 配置未给 maxBodyLength 时兜底（见《平台公共/01》tcpServer.maxContentLength）。 */
    private final int maxContentLength;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 抖动（ms）。见《04》。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public TcpServerStarter() {
        // 读取共享配置
        int bossThreads = config.getInt("hermitix.tcpServer.bossThreads", 2);
        int workerThreads = config.getInt("hermitix.tcpServer.workerThreads", 8);
        maxContentLength = config.getInt("hermitix.tcpServer.maxContentLength", 1024 * 1024);
        responseDelayMs = config.getInt("hermitix.tcpServer.responseDelayMs", 0);
        responseDelayJitterMs = config.getInt("hermitix.tcpServer.responseDelayJitterMs", 0);
        if (responseDelayMs > 0 || responseDelayJitterMs > 0) {
            log.info("全局响应延时已启用：基准 {}ms + 抖动 [0, {}]ms", responseDelayMs, responseDelayJitterMs);
        }
        routeStrategy = config.getString("hermitix.tcpServer.route.strategy", "port");
        routeConfig = config.getMap("hermitix.tcpServer.route.config");

        // 注册端点变更监听器（引擎实例由父类构造器创建）
        engine().setEndpointListener(this);

        // 创建共享线程池（各端口共用直到进程退出）：事件循环组 + 脚本线程池
        initNettyResources(bossThreads, workerThreads);
        log.info("TCP Server Starter 已初始化，脚本目录: {} (共享线程池 boss: {}, worker: {})",
            scriptDir, bossThreads, workerThreads);
    }

    /** 父类持有的引擎（单实例）。 */
    private TcpGroovyScriptEngine engine() {
        return (TcpGroovyScriptEngine) scriptEngine;
    }

    /** 组 codec 配置缺 maxBodyLength 时补全局默认（组内显式配置优先）。 */
    static Map<String, Object> applyDefaultMaxBody(Map<String, Object> codecConfig, int defaultMaxBody) {
        Map<String, Object> effective = codecConfig != null ? new HashMap<>(codecConfig) : new HashMap<>();
        effective.putIfAbsent("maxBodyLength", defaultMaxBody);
        return effective;
    }

    @Override
    protected String profileKey() {
        return "tcpServer";
    }

    @Override
    protected String serverName() {
        return "TCP";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return new TcpGroovyScriptEngine(scriptDir);
    }

    @Override
    protected Runnable createBootstrap() {
        return () -> {
            try {
                // 启动脚本引擎热加载（会自动扫描并触发 onEndpointsChanged）
                engine().startHotReload();

                // 保持线程存活
                Thread.currentThread().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.info("TCP 服务主线程中断");
            } catch (Exception e) {
                log.error("TCP 服务运行异常", e);
            }
        };
    }

    @Override
    protected synchronized void shutdown() {
        log.info("正在关闭所有 TCP 端口...");
        for (TcpServerBootstrap bootstrap : portBootstraps.values()) {
            bootstrap.shutdown();
        }
        portBootstraps.clear();
        // 脚本线程池、共享事件循环组、引擎由基类 stop() 统一释放
    }

    @Override
    public synchronized void onEndpointsChanged(Map<String, GroupEndpoint> endpoints) {
        log.info("检测到端点配置变更: {}", endpoints.values());

        Map<Integer, GroupEndpoint> newPortToEndpoint = buildPortMap(endpoints);
        // 端口/组已消失的手动停止标记随之清除，避免阻挡将来同端口的复用
        manualStoppedPorts.retainAll(newPortToEndpoint.keySet());

        closeStalePorts(newPortToEndpoint);
        startNewPorts(newPortToEndpoint);
    }

    /** 端口 → 组端点（按组名序确定性地择一；同端口被多组声明时告警）。 */
    private Map<Integer, GroupEndpoint> buildPortMap(Map<String, GroupEndpoint> endpoints) {
        Map<Integer, GroupEndpoint> newPortToEndpoint = new LinkedHashMap<>();
        endpoints.values().stream()
            .sorted(Comparator.comparing(GroupEndpoint::groupName))
            .forEach(ep -> {
                GroupEndpoint prev = newPortToEndpoint.putIfAbsent(ep.port(), ep);
                if (prev != null) {
                    log.warn("端口 {} 被多个交易组声明（'{}' 与 '{}'）——只服务组名序最小者 '{}'，"
                            + "另一组在本进程内不可达；请拆到不同端口（见《挡板运行时/02》）",
                        ep.port(), prev.groupName(), ep.groupName(), prev.groupName());
                }
            });
        return newPortToEndpoint;
    }

    /** 关闭不再需要或配置已变更的端口。 */
    private void closeStalePorts(Map<Integer, GroupEndpoint> newPortToEndpoint) {
        List<Integer> portsToRemove = new ArrayList<>();
        for (Map.Entry<Integer, TcpServerBootstrap> entry : portBootstraps.entrySet()) {
            GroupEndpoint newEp = newPortToEndpoint.get(entry.getKey());
            // 端口消失，或组的编解码器配置变更（重建 pipeline 需重启端口）
            if (newEp == null || entry.getValue().isEndpointChanged(newEp)) {
                portsToRemove.add(entry.getKey());
            }
        }
        for (Integer port : portsToRemove) {
            TcpServerBootstrap bootstrap = portBootstraps.remove(port);
            if (bootstrap != null) {
                log.info("关闭端口 {}（配置变更或已移除）", port);
                bootstrap.shutdown();
            }
        }
    }

    /** 启动新增的端口（按组注入编解码器配置；跳过手动停止的端口）。 */
    private void startNewPorts(Map<Integer, GroupEndpoint> newPortToEndpoint) {
        for (Map.Entry<Integer, GroupEndpoint> entry : newPortToEndpoint.entrySet()) {
            int port = entry.getKey();
            GroupEndpoint ep = entry.getValue();

            if (!portBootstraps.containsKey(port) && !manualStoppedPorts.contains(port)) {
                try {
                    TcpServerBootstrap bootstrap = newBootstrapFor(port, ep);
                    portBootstraps.put(port, bootstrap);
                    startBootstrapAsync(port, bootstrap);
                    log.info("启动端口: {} -> 组 '{}' (编解码器: {})", port, ep.groupName(), ep.codecType());
                } catch (Exception e) {
                    // 单个端口建 bootstrap 失败（如 codec 类型拼错）不应中断整轮端点 diff、连累无关端口
                    log.error("端口 {} 启动失败（如 codec 配置错误），跳过该端口: {}", port, e.toString());
                }
            }
        }
    }

    /** 为该端口/组建 bootstrap（合并全局 routeConfig 与该端口的 port 策略映射）。 */
    private TcpServerBootstrap newBootstrapFor(int port, GroupEndpoint ep) {
        Map<String, Object> mergedRouteConfig = new HashMap<>(routeConfig);
        Map<Integer, String> portMapping = new HashMap<>();
        portMapping.put(port, ep.groupName());
        mergedRouteConfig.put("portMapping", portMapping);
        return new TcpServerBootstrap(
            port, engine(), bossGroup, workerGroup,
            ep.groupName(),
            ep.codecType(), applyDefaultMaxBody(ep.codecConfig(), maxContentLength),
            routeStrategy, mergedRouteConfig, scriptExecutor, metrics,
            responseDelayMs, responseDelayJitterMs);
    }

    /** 异步启动端口；失败时只移除**自己**那条映射并补 shutdown（别误删健康的新监听 / 留无主 socket）。 */
    private void startBootstrapAsync(int port, TcpServerBootstrap bootstrap) {
        Thread t = new Thread(() -> {
            try {
                bootstrap.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable e) {
                // 只移除**自己**那条映射（可能已有新的同一端口 bootstrap 顶上），别误删健康的新监听
                portBootstraps.remove(port, bootstrap);
                // start() 可能在 bind 成功后才在收尾阶段抛：补一次 shutdown，别留无主监听 socket
                try {
                    bootstrap.shutdown();
                } catch (Exception ignored) {
                }
                log.error("端口 {} 启动失败，已移除以便重试: {}", port, e.toString());
            }
        }, "tcp-" + port);
        t.setDaemon(false);
        t.start();
    }

    // ===== 端口观测与手动启停 =====

    /** 手动停止的端口集合（跳过自动重启，直到手动恢复）。 */
    private final Set<Integer> manualStoppedPorts = ConcurrentHashMap.newKeySet();

    /** 当前端口状态清单（观测用）。**含手动停止的端口**（否则它们从清单消失、看不出被停过）。 */
    public synchronized List<Map<String, Object>> portStates() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<Integer, TcpServerBootstrap> entry : portBootstraps.entrySet()) {
            Map<String, Object> state = new HashMap<>();
            state.put("port", entry.getKey());
            state.put("started", entry.getValue().isStarted());
            state.put("codec", entry.getValue().getCodecType());   // TcpServerBootstrap（非 GroupEndpoint）
            state.put("manualStopped", false);
            result.add(state);
        }
        for (Integer port : manualStoppedPorts) {
            if (!portBootstraps.containsKey(port)) {
                Map<String, Object> state = new HashMap<>();
                state.put("port", port);
                state.put("started", false);
                state.put("codec", null);
                state.put("manualStopped", true);
                result.add(state);
            }
        }
        return result;
    }

    /** 手动停止指定端口（热扫描不再自动拉起，直到手动启动）。 */
    public synchronized void stopPort(int port) {
        TcpServerBootstrap bootstrap = portBootstraps.remove(port);
        if (bootstrap == null) {
            throw new IllegalStateException("端口 " + port + " 未在监听");
        }
        manualStoppedPorts.add(port);
        bootstrap.shutdown();
        log.info("手动停止端口: {}", port);
    }

    /** 手动启动指定端口：清除手动停止标记并触发重扫（onEndpointsChanged 重建端口）。 */
    public synchronized void startPort(int port) {
        if (portBootstraps.containsKey(port)) {
            throw new IllegalStateException("端口 " + port + " 已在监听");
        }
        manualStoppedPorts.remove(port);
        // 端点集没变（只是手动停过）——须**强制重发**通知，否则引擎的去重会跳过、端口起不来
        engine().forceNotifyEndpoints();
        if (!portBootstraps.containsKey(port)) {
            throw new IllegalStateException("端口 " + port + " 无可用配置");
        }
        log.info("手动启动端口: {}", port);
    }
}