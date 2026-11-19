package com.bb_docs.hermitix.load.metrics;

/**
 * 参数化子系统的监控统计。对应 Go 版 {@code internal/metrics.TDMStat}。
 *
 * <p>TDM 取数延迟**不计入 SUT 响应时间**，单独上报——
 * 否则"取不到数"会被误判成"SUT 慢"。
 */
public final class TdmStat {

    /** 取数总次数。 */
    public int fetchTotal;
    /** 归还总次数。 */
    public int releaseTotal;
    /** 取数失败次数。 */
    public int errorTotal;
    /** 预取队列剩余条数（瞬时值）。 */
    public int queueDepth;
    /** 取数延迟。 */
    public final LatencyStat fetchLatency = new LatencyStat();

    /** 独立副本。 */
    public TdmStat copy() {
        TdmStat out = new TdmStat();
        out.fetchTotal = fetchTotal;
        out.releaseTotal = releaseTotal;
        out.errorTotal = errorTotal;
        out.queueDepth = queueDepth;
        out.fetchLatency.mergeFrom(fetchLatency);
        return out;
    }

    /**
     * 并入另一个统计。
     *
     * <p><b>queueDepth 取最新而不是累加</b>：它是瞬时读数（此刻还剩几条），
     * 累加会得到一个只增不减的"深度"、趋于无穷且毫无意义。
     * 其余三个是计数器，累加。
     */
    public void mergeFrom(TdmStat src) {
        if (src == null) {
            return;
        }
        fetchTotal += src.fetchTotal;
        releaseTotal += src.releaseTotal;
        errorTotal += src.errorTotal;
        queueDepth = src.queueDepth;
        fetchLatency.mergeFrom(src.fetchLatency);
    }
}
