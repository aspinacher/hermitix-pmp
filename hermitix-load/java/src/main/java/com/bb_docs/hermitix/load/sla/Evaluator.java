package com.bb_docs.hermitix.load.sla;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.LatencyStat;
import com.bb_docs.hermitix.load.metrics.TxStat;
import com.bb_docs.hermitix.load.scenario.Sla;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * SLA 判定。与 Go 版 {@code internal/sla.Evaluator} 对应：判定是纯计算，
 * 独立于 reporter（reporter 只负责渲染）。
 *
 * <p><b>"数据不足"与"未达成"必须分开</b>：样本太少时分位数没有统计
 * 意义（10 个样本算 P99 只是第 10 个值），此时报"未达成"会让低 TPS
 * 场景永远红，而用户第一反应是引擎算错了。Go 侧同一条纪律
 * （{@code AllPassed} 里 insufficient 不算失败）。
 *
 * <p>每次判定独立：基于"跑完之后"的最终状态，过程中算分位数只会
 * 得到越来越准但一直不完整的数字。
 */
public final class Evaluator {

    private final List<Sla> rules;
    private final double elapsedSec;

    public Evaluator(List<Sla> rules, double elapsedSec) {
        this.rules = rules == null ? List.of() : rules;
        this.elapsedSec = elapsedSec;
    }

    /** 一条断言的判定结果。字段与 Go 版 {@code sla.Result} 对应。 */
    public static final class Result {
        public String name;
        public String metric;
        public String expected = "";
        public String actual = "";
        public boolean passed;
        /** 样本量不足——与"未达成"是两回事。 */
        public boolean insufficient;
        public String reason = "";

        /** insufficient 时 passed 也置真：调用方只看 passed 不该把"没法判定"当成"未达标"。 */
        Result markInsufficient(String actual, String reason) {
            this.actual = actual;
            this.insufficient = true;
            this.reason = reason;
            this.passed = true;
            return this;
        }
    }

    /** 逐条判定。全部判完再返回：某条规则写错不该让其他断言也失效。 */
    public List<Result> evaluate(Bucket total) {
        if (rules.isEmpty()) {
            return List.of();
        }
        List<Result> out = new ArrayList<>(rules.size());
        for (Sla rule : rules) {
            out.add(judge(rule, total));
        }
        return out;
    }

    private Result judge(Sla rule, Bucket total) {
        Result res = new Result();
        res.name = rule.name;
        res.metric = rule.metric;

        double threshold = rule.effectiveThreshold();
        res.expected = describeExpectation(rule, threshold);

        // 事务级指标从事务统计取;全局指标从桶取。
        com.bb_docs.hermitix.load.metrics.TxStat tx = null;
        if (rule.transaction != null && !rule.transaction.isEmpty()) {
            tx = total.tx.get(rule.transaction);
            if (tx == null) {
                return res.markInsufficient("-", "未采集到事务 " + rule.transaction + " 的数据");
            }
        }

        double value;
        try {
            value = metricValue(rule.metric, tx, total);
        } catch (InsufficientData e) {
            return res.markInsufficient("-", e.getMessage());
        }
        res.actual = formatValue(rule.metric, value);
        res.passed = compare(rule.comparator, value, threshold);
        return res;
    }

    /** 样本不足以判定时抛出的内部信号（Go 侧用返回值三元组）。 */
    private static final class InsufficientData extends RuntimeException {
        InsufficientData(String reason) {
            super(reason);
        }
    }

    private double metricValue(String metric, com.bb_docs.hermitix.load.metrics.TxStat tx, Bucket total) {
        switch (metric == null ? "" : metric) {
            case "errorRate":
                return total.errorRate();

            case "tps":
                if (elapsedSec <= 0) {
                    throw new InsufficientData("总时长为 0，无法计算 TPS");
                }
                return (double) total.iterations.get() / elapsedSec;

            case "iterations":
                return total.iterations.get();

            case "avg":
            case "max":
                // 这两个不吃样本数,只看累计计数有没有。
                LatencyStat src = total.netMs;
                if (tx != null) {
                    src = tx.latencyStat;
                }
                if (src.count == 0) {
                    throw new InsufficientData("没有任何样本");
                }
                return metric.equals("max") ? src.maxMs : src.avgMs();

            default:
                // 分位数指标:样本太少时分位数没有统计意义。
                if (percentOf(metric) < 0) {
                    throw new InsufficientData("未知指标 " + metric);
                }
                LatencyStat ps = total.netMs;
                if (tx != null) {
                    ps = tx.latencyStat;
                }
                if (ps.samples.size() < MIN_SAMPLES) {
                    throw new InsufficientData("分位数样本仅 " + ps.samples.size()
                            + " 个（少于 " + MIN_SAMPLES + " 个不足以判定）");
                }
                return LatencyStat.percentileOf(ps.samples, percentOf(metric));
        }
    }

    /** 分位数判定的最小样本数。10 个样本算 P99 没有意义（只是第 10 个值）。 */
    private static final double MIN_SAMPLES = 10;

    /** 指标名 → 分位数比例;不认识返回 -1。 */
    private static double percentOf(String metric) {
        switch (metric == null ? "" : metric) {
            case "p50":
                return 0.50;
            case "p90":
                return 0.90;
            case "p95":
                return 0.95;
            case "p99":
                return 0.99;
            default:
                return -1;
        }
    }

    private static boolean compare(String comparator, double value, double threshold) {
        switch (comparator == null ? "" : comparator) {
            case "lt":
                return value < threshold;
            case "gt":
                return value > threshold;
            default:
                return false; // 未知比较方向:不猜,判负
        }
    }

    private static String describeExpectation(Sla rule, double threshold) {
        String op = "lt".equals(rule.comparator) ? "<" : ">";
        String scope = (rule.transaction != null && !rule.transaction.isEmpty())
                ? rule.transaction : "全局";
        return (scope + " " + op + " " + formatValue(rule.metric, threshold)).trim();
    }

    /**
     * 按指标选格式。
     *
     * <p>分位数/时长类用整数毫秒（小数毫秒是伪精度）；比率用百分数
     * （更符合直觉）；TPS 保留一位。
     */
    public static String formatValue(String metric, double v) {
        switch (metric == null ? "" : metric) {
            case "errorRate":
                return String.format("%.2f%%", v * 100);
            case "tps":
                return String.format("%.1f TPS", v);
            case "iterations":
                return String.format("%d", (long) v);
            default:
                return String.format("%.0fms", v);
        }
    }

    /** 汇总统计。 */
    public static int[] summary(List<Result> results) {
        int passed = 0, failed = 0, insufficient = 0;
        for (Result r : results) {
            if (r.insufficient) {
                insufficient++;
            } else if (r.passed) {
                passed++;
            } else {
                failed++;
            }
        }
        return new int[]{passed, failed, insufficient};
    }

    /** 数据不足不算失败：无法判定与未达成是两回事。 */
    public static boolean allPassed(List<Result> results) {
        for (Result r : results) {
            if (!r.passed && !r.insufficient) {
                return false;
            }
        }
        return true;
    }

    /** 给人看的汇总段（日志与终局输出共用）。 */
    public static String render(List<Result> results) {
        if (results.isEmpty()) {
            return "";
        }
        int[] s = summary(results);
        StringJoiner sj = new StringJoiner("\n");
        sj.add("SLA: 达成 " + s[0] + " / 未达成 " + s[1] + " / 数据不足 " + s[2]);
        for (Result r : results) {
            String status = r.insufficient ? "数据不足" : (r.passed ? "达成" : "未达成");
            String line = String.format("  %-24s %-8s 期望 %s，实际 %s",
                    r.name, status, r.expected, r.actual);
            if (r.reason != null && !r.reason.isEmpty()) {
                line += "（" + r.reason + "）";
            }
            sj.add(line);
        }
        return sj.toString();
    }
}