package com.bb_docs.hermitix.orbit.spi;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 插件 SPI：**流式（SSE）接口的处理函数**。
 *
 * <p>与 {@link ApiHandler} 不同，它**不返回一次性响应**，而是持有一条长连接持续推送。路由声明与普通
 * 接口完全一致（`plugin.json` 的 `api`），只是 `handler` 类改成实现本接口——宿主据类型判定走流式。</p>
 *
 * <p>连接的作用域取自请求上下文（**项目 × 工作类型**）：宿主会把该作用域内的领域事件（载荷带
 * `projectId` / `workType` 的，如 `board.todo.changed`）自动转发给这条连接，处理器不必自己订阅。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
public interface SseHandler {

    /**
     * 连接建立时调用一次（可先推一帧快照）。返回后连接保持，直到客户端断开或服务停止。
     *
     * @param ctx  请求上下文（项目 / 工作类型 / 当前用户已解析）
     * @param sink 事件写入口
     * @return 连接结束时的清理回调（如退订）；无需清理返回 null
     */
    Runnable stream(ScriptContext ctx, SseSink sink);
}
