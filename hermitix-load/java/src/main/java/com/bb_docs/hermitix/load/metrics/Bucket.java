package com.bb_docs.hermitix.load.metrics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一个 1 秒时间桶的聚合结果，是 sink 与 controller 间交换的最小单位。
 *
 * <b>与 Go 版 {@code internal/metrics.Bucket} 逐字段对应</b>。
 * 字段名刻意保持一致（同样的 json tag），这样两版产出的 JSON
 * 能直接 diff——阶段 3 的指标比对要靠这个。
 *
 * <p><b>线程安全</b>：Go 版用 sync.Mutex，Java 版用并发容器与原子类。
 * 桶会被 runner 线程写、被 sink 线程读（sink 是异步的）。
 */
public final class Bucket {

    /** epoch 秒。 */
    public long ts;

    /** 本轮完成的迭代数。 */
    public final AtomicInteger iterations = new AtomicInteger();
    /** 本秒在用虚拟用户数（采样）。 */
    public final AtomicInteger vusers = new AtomicInteger();

    /** 流水线三段耗时。 */
    public final LatencyStat composeMs = new LatencyStat();
    public final LatencyStat netMs = new LatencyStat();
    public final LatencyStat processMs = new LatencyStat();

    /** 错误分类计数。固定六类，顺序稳定（报表列序依赖它）。 */
    public final Map<String, AtomicInteger> errors = new ConcurrentHashMap<>();
    /** 归一化错误消息计数。 */
    public final Map<String, AtomicInteger> errorsDetail = new ConcurrentHashMap<>();
    /** 事务统计。 */
    public final Map<String, TxStat> tx = new ConcurrentHashMap<>();

    /** 流水线健康度。 */
    public final AtomicInteger queueReqLen = new AtomicInteger();
    public final AtomicInteger queueResLen = new AtomicInteger();
    private volatile double connReuse;

    /** 参数化监控。 */
    public final TdmStat tdm = new TdmStat();

    public Bucket() {
        for (String k : ErrKind.ALL) {
            errors.put(k, new AtomicInteger());
        }
    }

    /** 连接复用率 0~1。瞬时值，取最新。 */
    public double connReuse() {
        return connReuse;
    }

    public void setConnReuse(double v) {
        this.connReuse = v;
    }

    /** 记一个错误分类。 */
    public void addError(String kind) {
        errors.computeIfAbsent(kind, k -> new AtomicInteger()).incrementAndGet();
    }

    /** 记一条归一化的错误消息。 */
    public void addErrorDetail(String msg) {
        errorsDetail.computeIfAbsent(msg, k -> new AtomicInteger()).incrementAndGet();
    }

    /** 记一次事务耗时。 */
    public void addTransaction(String name, double ms, String kind) {
        tx.computeIfAbsent(name, k -> new TxStat(k)).add(ms, kind);
    }

    /** 取（或建）事务统计。 */
    public TxStat getOrCreateTx(String name) {
        return tx.computeIfAbsent(name, TxStat::new);
    }

    /** 所有非 ok 的错误数。 */
    public int errorTotal() {
        int total = 0;
        for (Map.Entry<String, AtomicInteger> e : errors.entrySet()) {
            if (ErrKind.OK.equals(e.getKey())) {
                continue;
            }
            total += e.getValue().get();
        }
        return total;
    }

    /**
     * 失败迭代的占比（0~1）。
     *
     * <p><b>口径是"失败的迭代数 / 总迭代数"，不是"错误条目数 / 迭代数"。</b>
     * 一次迭代里可能同时记好几条错误（传输失败→脚本又抛异常），
     * 按条目算会突破 1——真机复现过 <b>200.00%</b>（Go 版已修，见
     * internal/metrics/bucket.go 的 ErrorRate）。这个错在本项目的 Go 侧
     * 存在过，所以 Java 侧从一开始就按失败迭代算。
     *
     * <p>拿不到精确的失败迭代数时（合并了多个 agent 的桶），
     * 用 min(错误条目数, 迭代数) 兜底：宁可保守，也不越界。
     */
    public double errorRate() {
        int denom = iterations.get() + errors.getOrDefault(ErrKind.INIT_FAILED, new AtomicInteger()).get();
        if (denom == 0) {
            return 0;
        }
        int errs = errorTotal();
        if (errs > denom) {
            errs = denom;
        }
        return (double) errs / denom;
    }

    /**
     * 合并另一个桶到本桶（多代理汇聚用）。
     *
     * <p>语义对齐 Go 版 {@code internal/metrics.Bucket.MergeFrom}：
     * 计数累加、samples 合并进池、errors/tx 按 kind 累加。
     * <b>分位数在合并后的样本全集上算，不对各代理的分位数求平均</b>——
     * 后者误差不可控。
     */
    public void mergeFrom(Bucket src) {
        iterations.addAndGet(src.iterations.get());
        vusers.set(Math.max(vusers.get(), src.vusers.get()));
        composeMs.mergeFrom(src.composeMs);
        netMs.mergeFrom(src.netMs);
        processMs.mergeFrom(src.processMs);
        for (var e : src.errors.entrySet()) {
            errors.computeIfAbsent(e.getKey(), k -> new AtomicInteger())
                    .addAndGet(e.getValue().get());
        }
        for (var e : src.errorsDetail.entrySet()) {
            errorsDetail.computeIfAbsent(e.getKey(), k -> new AtomicInteger())
                    .addAndGet(e.getValue().get());
        }
        for (var e : src.tx.entrySet()) {
            var mine = tx.computeIfAbsent(e.getKey(), k -> new TxStat(k));
            var theirs = e.getValue();
            mine.latencyStat.mergeFrom(theirs.latencyStat);
            for (var te : theirs.errors.entrySet()) {
                mine.errors.computeIfAbsent(te.getKey(), k -> new AtomicInteger())
                        .addAndGet(te.getValue().get());
            }
        }
        queueReqLen.set(Math.max(queueReqLen.get(), src.queueReqLen.get()));
        queueResLen.set(Math.max(queueResLen.get(), src.queueResLen.get()));
        // connReuse 取最新(瞬时值)
        setConnReuse(src.connReuse());
        tdm.mergeFrom(src.tdm);
    }

    /** 独立副本。交给 sink 的是副本，避免与 runner 的复用桶串。 */
    public Bucket snapshot() {
        Bucket out = new Bucket();
        out.ts = ts;
        out.iterations.set(iterations.get());
        out.vusers.set(vusers.get());
        out.composeMs.mergeFrom(composeMs);
        out.netMs.mergeFrom(netMs);
        out.processMs.mergeFrom(processMs);
        for (Map.Entry<String, AtomicInteger> e : errors.entrySet()) {
            out.errors.computeIfAbsent(e.getKey(), k -> new AtomicInteger())
                    .set(e.getValue().get());
        }
        for (Map.Entry<String, AtomicInteger> e : errorsDetail.entrySet()) {
            out.errorsDetail.computeIfAbsent(e.getKey(), k -> new AtomicInteger())
                    .set(e.getValue().get());
        }
        for (Map.Entry<String, TxStat> e : tx.entrySet()) {
            out.tx.put(e.getKey(), e.getValue().copy());
        }
        out.queueReqLen.set(queueReqLen.get());
        out.queueResLen.set(queueResLen.get());
        out.setConnReuse(connReuse);
        out.tdm.mergeFrom(tdm);
        return out;
    }

    /** 错误分类的有序列表（列序稳定，报表依赖它）。 */
    public List<String> errorKinds() {
        List<String> out = new ArrayList<>();
        for (String k : ErrKind.ALL) {
            if (errors.containsKey(k)) {
                out.add(k);
            }
        }
        return out;
    }

    /** 错误分类计数的快照（有序）。 */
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
