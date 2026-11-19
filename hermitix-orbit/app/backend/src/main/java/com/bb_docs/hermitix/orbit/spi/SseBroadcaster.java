package com.bb_docs.hermitix.orbit.spi;

import java.util.Map;

/**
 * SSE 广播口（内核注入给事件总线）：把已发布的领域事件按作用域转发给在线连接。
 *
 * <p>发布方（`ctx.publish`）与订阅连接（{@link SseHandler}）互不认识——由内核把「发布的事件」转到这里，
 * 本实现按载荷里的 `projectId` / `workType` 找连接。载荷不带作用域的事件（如 `board.mention`）不转发。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
@FunctionalInterface
public interface SseBroadcaster {

    /**
     * 广播一个已发布的领域事件。
     *
     * @param event   事件名
     * @param payload 载荷（含 `projectId` / `workType` 才能定位连接）
     */
    void broadcast(String event, Map<String, Object> payload);
}
