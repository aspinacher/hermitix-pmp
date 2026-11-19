package com.bb_docs.hermitix.orbit.agent.sink;

/**
 * 一条**取样记录**：把 JMeter 的 {@code SampleResult} 归一化成「字段名 → 值」的中性形状，
 * 供各数据源（JDBC / InfluxDB / MQ）按可配置的字段映射写出。
 *
 * <p>字段名是**平台侧统一约定的逻辑名**（见 {@link SchemaMapping}），与具体存储的列名解耦——
 * 「表结构可配置」正是靠这一层：配置把逻辑名映射到目标列 / tag / 字段。</p>
 */
public final class SampleRecord {

    /** 采样时间（epoch 毫秒） */
    public long timeMillis;
    /** 取样器名（label） */
    public String label = "";
    /** 响应时间（毫秒） */
    public long elapsedMs;
    /** 延迟（毫秒，首字节） */
    public long latencyMs;
    /** 连接时间（毫秒） */
    public long connectMs;
    /** 响应码（如 200 / 非 HTTP 取样器为空） */
    public String responseCode = "";
    /** 是否成功 */
    public boolean success;
    /** 线程名 */
    public String threadName = "";
    /** 线程组名 */
    public String groupThreads = "";
    /** 响应体字节数 */
    public long bytes;
    /** 请求体字节数 */
    public long sentBytes;
    /** 请求 URL（有则记） */
    public String url = "";
    /** 失败时的简短信息（成功时为空） */
    public String failureMessage = "";
    /** 所属执行 id（贯穿一次压测，便于在外部库里区分多轮） */
    public long executionId;
}
