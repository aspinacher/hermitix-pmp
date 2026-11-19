package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.script.EventPublisher;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.SseBroadcaster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * 领域事件的投递方（内核侧唯一实现，注入到 {@link ScriptContext#events}）。
 *
 * <p>与 {@link HookInvoker} 同一套约定：内核只认**事件名**，谁订阅、订阅后做什么由插件清单的
 * `eventHandlers` 决定。于是「压测执行 → 看板卡片」这类跨插件联动，发布方（性能）**不必知道**
 * 订阅方（看板）存在，订阅方停用也不影响发布方。</p>
 *
 * <p><b>绝不抛出</b>：一个坏监听方不能让发布事件的请求跟着失败，出错只记警告。</p>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
public class EventInvoker implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventInvoker.class);

    private final PluginRegistry registry;
    private final PluginLoader loader;
    private final DataAccess dataAccess;
    /** SSE 广播口：把已发布事件转给在线连接（按载荷作用域分发）；无该能力时为 null。 */
    private final SseBroadcaster streams;

    public EventInvoker(PluginRegistry registry, PluginLoader loader, DataAccess dataAccess) {
        this(registry, loader, dataAccess, null);
    }

    public EventInvoker(PluginRegistry registry, PluginLoader loader, DataAccess dataAccess, SseBroadcaster streams) {
        this.registry = registry;
        this.loader = loader;
        this.dataAccess = dataAccess;
        this.streams = streams;
    }

    /** 是否有插件订阅了该事件（没有就完全不必构造上下文）。 */
    public boolean hasSubscribers(String event) {
        return !registry.eventHandlers(event).isEmpty();
    }

    @Override
    public void publish(String event, Map<String, Object> payload) {
        if (event == null || event.isEmpty()) {
            return;
        }
        // 先转给在线 SSE 连接：与插件订阅无关，无人在线时是无操作
        if (streams != null) {
            streams.broadcast(event, payload);
        }
        for (Map<String, Object> entry : registry.eventHandlers(event)) {
            PluginLoader.LoadedPlugin plugin = (PluginLoader.LoadedPlugin) entry.get("plugin");
            try {
                ScriptContext context = new ScriptContext(dataAccess);
                context.event = event;
                context.payload = payload == null ? Map.of() : payload;
                loader.eventHandlerFor(plugin, entry).handle(context);
            } catch (Exception ex) {
                log.warn("事件处理失败：{} <- {}/{} -> {}", event, plugin.manifest.id, entry.get("handler"),
                        ex.getMessage());
            }
        }
    }
}
