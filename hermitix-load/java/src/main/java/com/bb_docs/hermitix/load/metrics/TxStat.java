package com.bb_docs.hermitix.load.metrics;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一个事务的统计。对应 Go 版 {@code internal/metrics.TxStat}。
 *
 * <p>同名事务在报表里聚合成一行。
 */
public final class TxStat {

    public final String name;

    /** 事务的耗时统计。 */
    public final LatencyStat latencyStat = new LatencyStat();

    /** 事务内的错误分类计数。 */
    public final Map<String, AtomicInteger> errors = new ConcurrentHashMap<>();

    public TxStat(String name) {
        this.name = name;
    }

    /** 记一次事务执行。 */
    public void add(double ms, String kind) {
        latencyStat.add(ms);
        errors.computeIfAbsent(kind, k -> new AtomicInteger()).incrementAndGet();
    }

    /** 独立副本。 */
    public TxStat copy() {
        TxStat out = new TxStat(name);
        out.latencyStat.mergeFrom(latencyStat);
        for (Map.Entry<String, AtomicInteger> e : errors.entrySet()) {
            out.errors.computeIfAbsent(e.getKey(), k -> new AtomicInteger())
                    .set(e.getValue().get());
        }
        return out;
    }

    /** 失败次数（传输错误 + 协议错误）。 */
    public int failed() {
        int n = 0;
        for (String k : new String[]{ErrKind.TRANSPORT_ERROR, ErrKind.PROTOCOL_ERROR}) {
            AtomicInteger v = errors.get(k);
            if (v != null) {
                n += v.get();
            }
        }
        return n;
    }

    /** 错误计数的只读快照（有序）。 */
    public Map<String, Integer> errorCounts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String k : ErrKind.ALL) {
            AtomicInteger v = errors.get(k);
            if (v != null) {
                out.put(k, v.get());
            }
        }
        return out;
    }
}
