package com.bb_docs.hermitix.orbit.script;

import java.util.Map;

/**
 * 领域事件发布口（宿主注入到 {@link ScriptContext}）：插件用它广播事件，别的插件订阅。
 *
 * <p>只此一个方法、且**投递失败不外溢**（宿主吞掉监听方的异常并记警告）——发布方发完即返回，
 * 永远不会因为"有人监听出错"而让当前请求失败。</p>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
@FunctionalInterface
public interface EventPublisher {

    /**
     * 发布一个事件。
     *
     * @param event 事件名（插件之间的字符串约定，如 `perf.execution.changed`）
     * @param payload 载荷（可为 null）
     */
    void publish(String event, Map<String, Object> payload);
}
