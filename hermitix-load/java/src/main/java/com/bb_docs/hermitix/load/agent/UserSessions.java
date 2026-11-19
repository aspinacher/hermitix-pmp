package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.httpdriver.Session;
import com.bb_docs.hermitix.load.proto.PluginDriver;
import com.bb_docs.hermitix.load.proto.DriverHandle;
import com.bb_docs.hermitix.load.proto.PluginSession;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按虚拟用户分派会话。
 *
 * <p><b>为什么需要按用户分派</b>：接上三段流水线后，真正的 I/O 发生在
 * 发送段的工人线程上（不再在虚拟用户自己的线程里），于是一个会话对象
 * 会被“非本用户线程”使用。会话是按用户隔离的状态（HTTP 的 Cookie jar、
 * 插件的连接句柄），共享它会让用户之间串状态——Go 的 httpclient 同样
 * 按 userID 分 Cookie jar（{@code internal/httpclient}）。
 *
 * <p><b>为什么这样是安全的</b>：每个虚拟用户的迭代是串行的——脚本发出
 * 一个请求后阻塞等响应，拿到才继续。所以同一 userId 永远不会有两个
 * 在途请求，同一会话不会被两个工人线程同时用；流水线的并发是
 * <b>跨用户</b>的。
 *
 * <p>会话惰性创建（首次用到时才建），与 Go 侧“按需建会话”一致：
 * 预建会让“脚本其实只用了 http 却把插件连接也开起来”。
 */
final class UserSessions implements AutoCloseable {

    /** HTTP 会话（每用户一个：Cookie 隔离）。 */
    private final ConcurrentHashMap<Integer, Session> http =
            new ConcurrentHashMap<>();

    /** 插件会话（每用户一个：连接句柄隔离）。 */
    private final ConcurrentHashMap<Integer, PluginSession> plugins =
            new ConcurrentHashMap<>();

    /** 插件驱动；null 表示本场景走内置 HTTP。 */
    private final DriverHandle pluginDriver;
    /** 插件的会话配置（endpoint/options 来自 script.protocol）。 */
    private final PluginDriver.SessionConfig pluginCfg;

    private final Duration connectTimeout;
    private final Duration requestTimeout;

    UserSessions(DriverHandle pluginDriver, PluginDriver.SessionConfig pluginCfg,
                 Duration connectTimeout, Duration requestTimeout) {
        this.pluginDriver = pluginDriver;
        this.pluginCfg = pluginCfg;
        this.connectTimeout = connectTimeout;
        this.requestTimeout = requestTimeout;
    }

    /** 是否走插件（决定 msg 怎么解释）。 */
    boolean usesPlugin() {
        return pluginDriver != null;
    }

    /**
     * 执行一次交互。按 userId 取该用户的会话。
     *
     * <p>msg 的解释按驱动分：插件要 Map（驱动自定义报文），
     * HTTP 要 {@link HttpRequest}。混用会被明确拦下——静默当成对方解释
     * 会得到“发了空 payload”的假成功（Go 侧栽过）。
     */
    Result execute(int userId, String step, Object msg) {
        if (pluginDriver != null) {
            PluginSession s = plugins.computeIfAbsent(userId,
                    k -> new PluginSession(pluginDriver, pluginCfg));
            // 宿主实测耗时作兜底:插件没自报 durationMs 时至少不谎报"瞬时完成"
            // (早先这里恒 Duration.ZERO,插件路径的 netMs 样本全是 0)。
            long t0 = System.nanoTime();
            String resp = s.doOnce(step, msg);
            java.time.Duration elapsed = java.time.Duration.ofNanos(System.nanoTime() - t0);
            return DriverJson.parse(resp, step, elapsed);
        }
        Session s = http.computeIfAbsent(userId,
                k -> new Session(userId, connectTimeout, requestTimeout));
        if (!(msg instanceof HttpRequest)) {
            return Result.failed(step, new IllegalStateException(
                    "HTTP 驱动需要 com.bb_docs.hermitix.load.api.HttpRequest，实得 "
                            + (msg == null ? "null" : msg.getClass().getName())
                            + "（协议脚本请用 api.send，并把 script.protocol.driver "
                            + "指向插件）"), com.bb_docs.hermitix.load.api.ErrKind.SCRIPT_ERROR);
        }
        return s.execute(step, msg);
    }

    /** 关掉全部会话。收尾路径调用，幂等。 */
    @Override
    public void close() {
        List<Exception> first = new ArrayList<>();
        for (PluginSession s : plugins.values()) {
            try {
                s.close();
            } catch (Exception e) {
                first.add(e); // 一个会话关不掉不该让其余的漏关
            }
        }
        plugins.clear();
        for (Session s : http.values()) {
            try {
                // Session.close() 抛 checked IOException（关连接会失败），
                // 所以这里必须 catch Exception 而不是 RuntimeException——
                // 只捕运行时异常的话编译期就报"未报告的异常"。
                s.close();
            } catch (Exception e) {
                first.add(e);
            }
        }
        http.clear();
        if (!first.isEmpty()) {
            // 包成运行时异常:close() 的契约是"尽力关掉",调用方收尾时
            // 不该因为关会话失败而中断报表输出。
            throw new RuntimeException("关闭会话时出错: " + first.get(0), first.get(0));
        }
    }

    /** 已建会话数（诊断用）。 */
    int count() {
        return http.size() + plugins.size();
    }
}
