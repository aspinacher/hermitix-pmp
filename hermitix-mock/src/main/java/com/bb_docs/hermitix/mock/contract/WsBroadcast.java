package com.bb_docs.hermitix.mock.server.contract;

/**
 * WebSocket **主动推送**（M08 补完）：向本交易组建立的 WS 会话广播文本帧。
 *
 * <p>典型组合：**JOB 调度 + 脚本广播**（cron 每秒推行情/报价）——G6 的完整语义。
 * 广播范围为**同一交易组**建立的 WS 连接（组内闭环，与 SessionStore 的组隔离一致）；
 * 组热加载/卸载即清空注册表（既有连接不关闭，由连接自身生命周期管理）。
 */
public interface WsBroadcast {

    /**
     * 向本组所有活跃 WS 客户端推送文本帧。
     *
     * @return 成功写入的连接数（已关闭/不可写的连接自动跳过并清理）
     */
    int broadcast(String text);

    /** 当前活跃（已注册未断开）的 WS 客户端数。 */
    int clientCount();
}
