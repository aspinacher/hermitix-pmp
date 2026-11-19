package com.bb_docs.hermitix.load.scenario;

import java.util.Map;

/** SLA 规则声明——与 Go 版 {@code internal/scenario.SLA} 逐字段对应。 */
public final class Sla {

    public String name;
    /** 事务名；空表示全局。 */
    public String transaction;
    /** avg|p50|p90|p95|p99|max|errorRate|tps。 */
    public String metric;
    /** lt | gt。 */
    public String comparator;
    /** tps 用（无量纲）。 */
    public double threshold;
    /** 时延类用（ms）。 */
    public double thresholdMs;
    /** errorRate 用（0~1 比例）。 */
    public double thresholdPercent;

    /** 生效阈值：按 metric 取对应字段（Go 版 EffectiveThreshold 同语义）。 */
    public double effectiveThreshold() {
        switch (metric) {
            case "errorRate":
                return thresholdPercent;
            case "tps":
                return threshold;
            default:
                return thresholdMs;
        }
    }

    public static Sla fromMap(Map<String, Object> m) {
        Sla s = new Sla();
        s.name = Str.str(m, "name");
        s.transaction = Str.str(m, "transaction");
        s.metric = Str.str(m, "metric");
        s.comparator = Str.str(m, "comparator");
        s.threshold = Str.dbl(m, "threshold");
        s.thresholdMs = Str.dbl(m, "thresholdMs");
        s.thresholdPercent = Str.dbl(m, "thresholdPercent");
        return s;
    }
}
