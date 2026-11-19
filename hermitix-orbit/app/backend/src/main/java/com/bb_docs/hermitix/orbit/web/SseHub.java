package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.SseBroadcaster;
import com.bb_docs.hermitix.orbit.spi.SseHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * SSE 广播中心（内核单例）：维护「项目 × 工作类型 → 在线连接」，把作用域内的领域事件转发给订阅者。
 *
 * <p>发布方（`ctx.publish`）不必知道有谁在连接；{@link com.bb_docs.hermitix.orbit.plugin.EventInvoker}
 * 把已发布事件转到这里（{@link #broadcast}），由本类按载荷里的 `projectId` / `workType` 找连接。
 * 载荷不带作用域的事件（如 `board.mention`）不转发。</p>
 *
 * <p>心跳由一个**守护调度线程**定时给每条连接写注释行，避免空闲长连接被中间层掐断。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
public class SseHub implements SseBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(SseHub.class);

    /** 心跳间隔：够密以免被代理的超时掐断，又不至于空刷。 */
    private static final long HEARTBEAT_SECONDS = 15;

    /** 作用域键（`<projectId>/<workType>`）→ 该作用域下的连接集合。 */
    private final Map<String, Set<SseConnection>> subscribers = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    private final ScheduledExecutorService heartbeat;

    public SseHub(ObjectMapper json) {
        this.json = json;
        this.heartbeat = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** 为一条请求建立 SSE 连接并调用处理器的 {@link SseHandler#stream}。 */
    public void open(ScriptContext ctx, HttpResponseSink sink, SseHandler handler) {
        SseConnection connection = new SseConnection(sink, json);
        String key = keyOf(ctx.project == null ? null : ctx.project.get("id"), ctx.workType);
        Set<SseConnection> members = key == null
                ? null
                : subscribers.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
        if (members != null) {
            members.add(connection);
        }
        ScheduledFuture<?> ticker = heartbeat.scheduleAtFixedRate(
                connection::ping, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
        connection.onClose(() -> {
            if (members != null) {
                members.remove(connection);
            }
            ticker.cancel(false);
        });
        // 响应此时已开流（首帧 retry 已写），stream() 抛错只能关掉连接——不能再回 JSON 信封了
        try {
            connection.onClose(handler.stream(ctx, connection));
        } catch (RuntimeException ex) {
            log.warn("SSE 流处理失败：{}", ex.getMessage());
            connection.close();
        }
    }

    @Override
    public void broadcast(String event, Map<String, Object> payload) {
        if (payload == null) {
            return;
        }
        String key = keyOf(payload.get("projectId"), payload.get("workType"));
        Set<SseConnection> members = key == null ? null : subscribers.get(key);
        if (members == null || members.isEmpty()) {
            return;
        }
        for (SseConnection connection : members) {
            connection.send(event, payload);
        }
    }

    /** 作用域键；缺 `projectId` 或 `workType`（空串也算缺）返回 null（不转发）。 */
    private static String keyOf(Object projectId, Object workType) {
        if (projectId == null || workType == null) {
            return null;
        }
        String type = workType.toString();
        return type.isEmpty() ? null : projectId + "/" + type;
    }
}
