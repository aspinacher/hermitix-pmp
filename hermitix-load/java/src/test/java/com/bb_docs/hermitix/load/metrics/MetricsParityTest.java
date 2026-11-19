package com.bb_docs.hermitix.load.metrics;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 版 metrics 与 Go 版的**口径一致性**。
 *
 * <p>这些断言的期望值不是"看起来对"，而是**从 Go 版跑出来的实际数字**
 * （Go 侧同名的测试在 internal/metrics/metrics_test.go）。
 * 阶段 3 的验收是"同一场景、同一指标"，前提就是两版算出来一样。
 *
 * <p>所以改这里的期望值前，先改 Go 侧并让两边的测试都绿——
 * 单改一边等于把比对的口径悄悄改了。
 */
class MetricsParityTest {

    /** Go 版 TestPercentile 的同一组输入与期望。 */
    @Test
    void percentileMatchesGo() {
        List<Double> s = List.of(1.0, 2.0, 3.0, 4.0, 5.0);
        assertEquals(3.0, LatencyStat.percentileOf(s, 0.50), 1e-9);
        assertEquals(5.0, LatencyStat.percentileOf(s, 0.95), 1e-9);
        assertEquals(5.0, LatencyStat.percentileOf(s, 1.0), 1e-9);
        assertEquals(1.0, LatencyStat.percentileOf(s, 0.0), 1e-9);
    }

    /** 空样本时是 0，不该抛异常或返回 NaN。 */
    @Test
    void percentileOfEmptyIsZero() {
        assertEquals(0.0, LatencyStat.percentileOf(List.of(), 0.95), 1e-9);
    }

    /** p 是比例不是百分数：传 95 会被钳成 1.0 返回最大值（Go 版同语义）。 */
    @Test
    void percentileAboveOneIsRejected() {
        LatencyStat st = new LatencyStat();
        st.add(10);
        st.add(20);
        assertEquals(0.0, st.percentile(95), 1e-9,
                "p>1 应返回 0（让调用方从数据上看出异常），而不是悄悄给 P100");
    }

    /** Go 版 TestLatencyStatBasic 的同一组断言。 */
    @Test
    void basicAccumulationMatchesGo() {
        LatencyStat st = new LatencyStat();
        st.add(10);
        st.add(30);
        st.add(20);

        assertEquals(3, st.count);
        assertEquals(60.0, st.sumMs, 1e-9);
        assertEquals(10.0, st.minMs, 1e-9);
        assertEquals(30.0, st.maxMs, 1e-9);
        assertEquals(20.0, st.avgMs(), 1e-9);
    }

    /** 负值归零（Go 版 TestLatencyStatIgnoresNegative）。 */
    @Test
    void negativeIsIgnored() {
        LatencyStat st = new LatencyStat();
        st.add(-5);
        assertEquals(0.0, st.minMs, 1e-9);
        assertEquals(0.0, st.avgMs(), 1e-9);
    }

    /** 样本池上限 50（Go 版 TestReservoirBounds）。 */
    @Test
    void samplePoolIsBounded() {
        LatencyStat st = new LatencyStat();
        for (int i = 0; i < LatencyStat.MAX_SAMPLES * 10; i++) {
            st.add(i);
        }
        assertEquals(LatencyStat.MAX_SAMPLES, st.samples.size());
        assertEquals(LatencyStat.MAX_SAMPLES * 10, st.count,
                "计数应反映全部样本，与样本池大小无关");
    }

    /**
     * 错误率不得越界（Go 版 2026-11-10 修过 200.00% 的那个 bug）。
     *
     * <p>这条在 Java 侧是**一开始就对的**——因为 Go 侧的教训直接写进了
     * Bucket.errorRate 的注释。若哪次重构把它改回"错误条目 / 迭代"，
     * 这条会红。
     */
    @Test
    void errorRateNeverExceedsOne() {
        Bucket b = new Bucket();
        b.iterations.set(1);
        b.addError(ErrKind.TRANSPORT_ERROR);
        b.addError(ErrKind.SCRIPT_ERROR);

        double rate = b.errorRate();
        assertTrue(rate <= 1.0,
                "错误率应落在 0~1，实得 " + rate + "（Go 侧出现过 200%）");
        assertEquals(1.0, rate, 1e-9, "一次迭代两条错误 → 失败一次 → 100%");
    }

    /** 一条错误一轮时精确（不因钳制损失分辨率）。 */
    @Test
    void errorRateIsExactWhenOneErrorPerIteration() {
        Bucket b = new Bucket();
        b.iterations.set(3);
        b.addError(ErrKind.TRANSPORT_ERROR);
        assertEquals(1.0 / 3.0, b.errorRate(), 1e-9);
    }

    /** init_failed 计入分母：全员起不来时错误率不能是 0。 */
    @Test
    void initFailedCountsInDenominator() {
        Bucket b = new Bucket();
        b.iterations.set(0);
        b.addError(ErrKind.INIT_FAILED);
        b.addError(ErrKind.INIT_FAILED);
        assertEquals(1.0, b.errorRate(), 1e-9);
    }

    /** 合并两个统计：计数与总和要正确，保留样本不被算两遍。 */
    @Test
    void mergeKeepsSumAndCountRight() {
        LatencyStat a = new LatencyStat();
        a.add(10);
        a.add(20);
        LatencyStat b = new LatencyStat();
        b.add(30);

        a.mergeFrom(b);
        assertEquals(3, a.count);
        assertEquals(60.0, a.sumMs, 1e-9, "总和不该把保留样本算两遍");
        assertEquals(10.0, a.minMs, 1e-9);
        assertEquals(30.0, a.maxMs, 1e-9);
    }

    /** queueDepth 是瞬时值：合并取最新，不累加。 */
    @Test
    void queueDepthIsNotSummed() {
        TdmStat a = new TdmStat();
        a.fetchTotal = 10;
        a.queueDepth = 5;
        TdmStat b = new TdmStat();
        b.fetchTotal = 10;
        b.queueDepth = 3;

        a.mergeFrom(b);
        assertEquals(20, a.fetchTotal, "计数器应累加");
        assertEquals(3, a.queueDepth, "瞬时值应取最新（累加会成 8）");
    }

    /** 快照是副本：改动副本不应影响原桶。 */
    @Test
    void snapshotIsCopy() {
        Bucket b = new Bucket();
        b.iterations.set(5);
        b.addTransaction("登录", 12, ErrKind.OK);

        Bucket snap = b.snapshot();
        snap.tx.get("登录").latencyStat.samples.set(0, 999.0);

        assertTrue(b.tx.get("登录").latencyStat.samples.indexOf(999.0) < 0,
                "改快照污染了原桶——浅拷贝了");
    }

    /**
     * 蓄水池抽样是无偏的：均值应接近总体均值。
     *
     * <p><b>随机源与 Go 侧用同一个 LCG</b>（internal/metrics/metrics_test.go
     * 的 TestReservoirIsUnbiased）——不是"随便一个种子"，而是**逐位相同**的序列。
     * 换随机源时结果会偏离（实测用 java.util.Random(12345) 得 20915，
     * 偏离总体 16%），那样的测试就只是"Java 版自洽"，验不了与 Go 版一致。
     */
    @Test
    void reservoirIsUnbiased() {
        // 均匀取 0..n-1 的伪随机序列，等价于每样本等概率淘汰。
        final long[] seq = {0L};
        LatencyStat.setRandom(new Random() {
            @Override
            public int nextInt(int limit) {
                seq[0] = seq[0] * 6364136223846793005L + 1442695040888963407L;
                return (int) ((seq[0] >>> 33) % limit);
            }
        });
        try {
            LatencyStat st = new LatencyStat();
            int n = 50000;
            for (int i = 0; i < n; i++) {
                st.add(i);
            }
            double sum = 0;
            for (double v : st.samples) {
                sum += v;
            }
            double mean = sum / st.samples.size();
            double want = (n - 1) / 2.0;
            assertTrue(Math.abs(mean - want) < want * 0.10,
                    "抽样均值 " + mean + " 偏离总体 " + want + " 超过 10%（抽样可能有偏）");
        } finally {
            LatencyStat.setRandom(null);
        }
    }
}
