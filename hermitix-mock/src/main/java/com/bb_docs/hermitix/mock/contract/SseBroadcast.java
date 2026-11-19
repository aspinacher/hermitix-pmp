package com.bb_docs.hermitix.mock.server.contract;

/**
 * SSE **主动推送**（M14）：向本交易组建立的 SSE 长连接广播事件帧（{@code data: <文本>}）。
 *
 * <p>与 {@link WsBroadcast}（M08）对称：广播范围为**同一交易组**建立的 SSE 连接
 * （组内闭环，与 SessionStore 的组隔离一致）；组热加载/卸载即清空注册表。
 * 典型组合：JOB 调度 + 脚本广播 / 内部端点跨进程推（HTTP 长连接替代 WS，客户端零依赖）。
 */
public interface SseBroadcast {

    /**
     * 向本组所有活跃 SSE 连接推送一条事件（{@code data: 文本} 帧）。
     *
     * @return 成功写入的连接数（已关闭/不可写的连接自动跳过并清理）
     */
    int broadcast(String text);

    /** 当前活跃（已注册未断开）的 SSE 连接数。 */
    int clientCount();
}
