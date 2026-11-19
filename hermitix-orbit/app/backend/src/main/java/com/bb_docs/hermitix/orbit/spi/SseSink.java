package com.bb_docs.hermitix.orbit.spi;

/**
 * SSE 写入口：流式处理器用它把事件推给浏览器（渲染成 `event:` + `data:` 帧）。
 *
 * <p>线程安全，可从任意线程调用；连接已断开时写入**静默丢弃**（调用方不必感知）。
 * 连接的生命周期（心跳、断线清理、响应完结）由宿主管理，处理器只管往里写。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
public interface SseSink {

    /**
     * 推一个事件。
     *
     * @param event 事件名（前端按它分流，如 `board.todo.changed`）；可为 null（只发数据帧）
     * @param data  载荷（序列化成 JSON 放进 `data:`）；可为 null
     */
    void send(String event, Object data);
}
