package com.bb_docs.hermitix.load.metrics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 耗时统计：最小/最大/总和 + 蓄水池抽样。
 *
 * <b>与 Go 版 {@code internal/metrics.LatencyStat} 逐行对应</b>——
 * 分位数算法、抽样上限、合并语义都要一致，否则阶段 3 的
 * "同一场景、同一指标" 比对会逐字段对不上。
 *
 * <p>抽样上限 50 是为了让上报带宽恒定（与 TPS 无关）。
 * 分位数在**合并后的样本全集**上算，不对各 agent 的分位数求平均——
 * 后者误差不可控（docs/05）。
 */
public final class LatencyStat {

    /** 每个统计项保留的抽样样本上限。 */
    public static final int MAX_SAMPLES = 50;

    public int count;
    public double minMs;
    public double maxMs;
    public double sumMs;
    public List<Double> samples = new ArrayList<>();

    /** 蓄水池抽样用的随机源。测试可注入确定序列。 */
    private static Random rand = new Random();

    /** 注入确定随机源（测试用）。传 null 恢复默认。 */
    public static void setRandom(Random r) {
        rand = r == null ? new Random() : r;
    }

    /** 取下一个 [0, limit) 的随机下标。 */
    static int randIndex(int limit) {
        return rand.nextInt(limit);
    }

    public LatencyStat() {}

    public LatencyStat(LatencyStat other) {
        this.count = other.count;
        this.minMs = other.minMs;
        this.maxMs = other.maxMs;
        this.sumMs = other.sumMs;
        this.samples = new ArrayList<>(other.samples);
    }

    /**
     * 记录一个样本。
     *
     * <p>负值归零：耗时不可能为负，出现负值说明上游算错了，
     * 而带着它进平均值会把整段报表拉歪。
     */
    // synchronized:多用户引擎共享一个 total 桶时,这个对象会被多个
    // 用户线程并发写。Go 版无锁是因为每用户每轮一个独立桶、合并在
    // reporter 侧做;Java 最小引擎(阶段4)直接共享桶,所以锁加在这里——
    // 单线程行为完全不变,只是并发下不丢样本、不损坏 samples 列表。
    public synchronized void add(double ms) {
        if (ms < 0) {
            ms = 0;
        }
        count++;
        sumMs += ms;
        // 首个样本直接取，否则最小值永远是 0（零值）。
        if (count == 1 || ms < minMs) {
            minMs = ms;
        }
        if (ms > maxMs) {
            maxMs = ms;
        }
        keepSample(ms, count);
    }

    /**
     * 蓄水池规则：池未满直接放入；已满时第 n 个样本以 MAX_SAMPLES/n
     * 的概率替换池中随机一个。
     *
     * <p>这是无偏抽样：每个样本进入样本池的概率相同，
     * 合并多 agent 的样本后仍然是总体分布的无偏估计。
     */
    private void keepSample(double ms, int n) {
        if (samples.size() < MAX_SAMPLES) {
            samples.add(ms);
            return;
        }
        int idx = randIndex(n);
        if (idx < MAX_SAMPLES) {
            samples.set(idx, ms);
        }
    }

    /** 平均耗时。无样本时 0。 */
    public double avgMs() {
        if (count == 0) {
            return 0;
        }
        return sumMs / count;
    }

    /**
     * 分位数。
     *
     * <p>p 必须是 0~1 的比例（如 0.95）。<b>传 95 这种百分数不报错</b>，
     * 而是被钳成 1.0 后返回最大值——看起来数字合理，实际拿到的是 P100。
     * 所以 p > 1 显式返回 0，让调用方从数据上看出异常。
     */
    public double percentile(double p) {
        if (p > 1) {
            return 0;
        }
        return percentileOf(samples, p);
    }

    /**
     * 对样本排序后取分位数。不改调用方的切片。
     *
     * <p>最近秩法（向上取整到整数秩），不做线性插值——长尾场景下
     * 插值会造出实际不存在的值。
     */
    public static double percentileOf(List<Double> samples, double p) {
        int n = samples.size();
        if (n == 0) {
            return 0;
        }
        double[] sorted = new double[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = samples.get(i);
        }
        Arrays.sort(sorted);
        if (p <= 0) {
            return sorted[0];
        }
        if (p >= 1) {
            return sorted[n - 1];
        }
        int rank = (int) Math.ceil(p * n) - 1;
        if (rank < 0) {
            rank = 0;
        }
        if (rank >= n) {
            rank = n - 1;
        }
        return sorted[rank];
    }

    /**
     * 并入另一个统计的样本。
     *
     * <p>n 是并入后的累计数量。合并时样本总量可能超过 MAX_SAMPLES，
     * 继续按蓄水池规则淘汰，保证合并后的样本仍是总体分布的无偏抽样。
     */
    public void mergeSample(int n, double ms) {
        sumMs += ms;
        keepSample(ms, n);
    }

    /** 累加计数、最小/最大与样本（合并两个统计）。 */
    public void mergeFrom(LatencyStat src) {
        if (src == null || src.count == 0) {
            return;
        }
        // SumMs 按"源全量总和 - 源保留样本之和"补上：mergeSample 已经
        // 计入保留样本，直接搬 src.sumMs 会让那几十个值被算两遍。
        double kept = 0;
        for (double v : src.samples) {
            kept += v;
        }
        for (double v : src.samples) {
            mergeSample(count + 1, v);
        }
        count += src.count;
        sumMs += src.sumMs - kept;
        if (count == src.count || src.minMs < minMs) {
            minMs = src.minMs;
        }
        if (src.maxMs > maxMs) {
            maxMs = src.maxMs;
        }
    }

    /** 只读副本。 */
    public LatencyStat copy() {
        return new LatencyStat(this);
    }

    /** 只读的样本视图。 */
    public List<Double> samplesView() {
        return Collections.unmodifiableList(samples);
    }
}
