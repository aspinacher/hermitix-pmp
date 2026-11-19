package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.metrics.LatencyStat;
import com.bb_docs.hermitix.load.metrics.TxStat;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 桶的差分：把"累计快照"变成"该秒的增量桶"。
 *
 * <p><b>为什么需要它</b>：Go 侧 runner 每轮 emit 一个增量小桶
 * （该轮 Iterations=1），sink 侧再按秒合并。Java 最小引擎是
 * 所有用户共享一个累计 total 桶——直接 emit 快照的话，jsonl 每行
 * 是累计值而不是该秒增量，与 Go 的 jsonl 语义对不上（复盘时
 * "这一秒发生了什么"会被累计曲线盖住）。
 *
 * <p>差分规则：计数类取差（iterations/vusers/errors/tx），
 * 耗时类的 count/sumMs/minMs 取差，samples 取新桶的（抽取是
 * "近似样本"而非精确全集，与 Go 的分位数合并语义一致：
 * 合并后的近似分位数，不是对增量求平均）。
 */
public final class Buckets {

    private Buckets() {
    }

    public static Bucket diff(Bucket newer, Bucket older) {
        Bucket out = new Bucket();
        out.ts = newer.ts;
        out.iterations.set(max0(newer.iterations.get() - older.iterations.get()));
        out.vusers.set(newer.vusers.get());
        out.queueReqLen.set(newer.queueReqLen.get());
        out.queueResLen.set(newer.queueResLen.get());
        out.setConnReuse(newer.connReuse());

        // Bucket 的三段耗时字段是 final——不能整对象替换,只能就地填。
        fillInto(out.composeMs, newer.composeMs, older.composeMs);
        fillInto(out.netMs, newer.netMs, older.netMs);
        fillInto(out.processMs, newer.processMs, older.processMs);

        for (String k : ErrKind.ALL) {
            int d = newer.errors.getOrDefault(k, ZERO).get()
                    - older.errors.getOrDefault(k, ZERO).get();
            if (d > 0) {
                out.errors.get(k).addAndGet(d);
            }
        }
        for (var e : newer.errorsDetail.entrySet()) {
            int d = e.getValue().get()
                    - older.errorsDetail.getOrDefault(e.getKey(), ZERO).get();
            if (d > 0) {
                out.addErrorDetail(e.getKey());
                out.errorsDetail.get(e.getKey()).addAndGet(d - 1);
            }
        }
        for (var e : newer.tx.entrySet()) {
            TxStat nt = e.getValue();
            TxStat ot = older.tx.get(e.getKey());
            TxStat merged = new TxStat(e.getKey());
            // TxStat 构造时已带 latencyStat(final)——直接填进去
            fillInto(merged.latencyStat, nt.latencyStat,
                    ot == null ? new LatencyStat() : ot.latencyStat);
            for (String k : ErrKind.ALL) {
                int d = nt.errors.getOrDefault(k, ZERO).get()
                        - (ot == null ? 0 : ot.errors.getOrDefault(k, ZERO).get());
                if (d > 0) {
                    // TxStat 的 errors 是懒建的空 map(不像 Bucket 预填六类)
                    merged.errors.computeIfAbsent(k, x -> new AtomicInteger()).addAndGet(d);
                }
            }
            out.tx.put(e.getKey(), merged);
        }
        return out;
    }

    /** 把 newer-older 的差填进 target(就地填:Bucket/TxStat 的字段是 final)。 */
    private static void fillInto(LatencyStat target, LatencyStat newer, LatencyStat older) {
        target.count = max0(newer.count - older.count);
        target.sumMs = Math.max(0, newer.sumMs - older.sumMs);
        target.minMs = target.count == 0 ? 0 : newer.minMs;
        target.maxMs = target.count == 0 ? 0 : newer.maxMs;
        target.samples.addAll(newer.samples.subList(0,
                Math.min(newer.samples.size(), LatencyStat.MAX_SAMPLES)));
    }

    private static int max0(int v) {
        return Math.max(0, v);
    }

    private static final AtomicInteger ZERO = new AtomicInteger();
}
