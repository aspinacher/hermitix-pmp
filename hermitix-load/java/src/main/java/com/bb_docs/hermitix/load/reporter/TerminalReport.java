package com.bb_docs.hermitix.load.reporter;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.metrics.LatencyStat;
import com.bb_docs.hermitix.load.metrics.TxStat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 终端报表：实时视图与终局视图。
 *
 * <p>与 Go 版 {@code internal/reporter} 的 renderLive / renderFinal 对应，
 * **输出格式逐字一致**——阶段 3 的指标比对是两版的报告直接 diff，
 * 差一个空格都会变成噪声。
 *
 * <p>两条渲染上的讲究（照抄 Go 版）：
 *
 * <ul>
 *   <li><b>错误率不只显示百分比</b>：错误量极少时 {@code %.2f} 会印成 0.00%，
 *       与"真的是 0"完全同形。所以数值被精度吃掉时把分子分母一起显示。</li>
 *   <li><b>毫秒按量级选精度</b>：三段耗时都在毫秒以下，固定一位小数会全印成 0.0，
 *       那让"接上了观测"和"恒为 0"在屏幕上毫无区别。</li>
 * </ul>
 */
public final class TerminalReport {

    /** SLA 判定的一行。 */
    public record SlaRow(String name, String metric, String expected,
                         String actual, boolean passed, boolean insufficient) {
    }

    /**
     * 换行一律用 \n，**不用 System.lineSeparator()**：
     * 那是平台相关的（Windows 上是 \r\n），而 Go 侧固定用 \n。
     * 两版输出差一个字节，阶段 3 的 diff 就会把整份报告报成不同。
     */
    private static final String NL = String.valueOf((char) 10);

    private TerminalReport() {
    }

    /** 实时视图。 */
    public static String renderLive(Snapshot s) {
        StringBuilder sb = new StringBuilder();
        sb.append("[场景运行中] 已运行 ").append(roundSeconds(s.elapsed())).append("\n");
        sb.append(String.format("  TPS %.1f   迭代累计 %d   错误率 %s" + NL,
                s.tps(), s.iterations(), percentText(s.errorRate() * 100,
                s.errorTotal(), s.iterations())));

        // 流水线三段：这一块是 hermitix-load 特有的诊断能力。
        // 没有它，"TPS 上不去"永远说不清是 SUT 慢还是引擎自己堵了。
        sb.append(String.format("  组装段 %sms   网络段 %sms   处理段 %sms" + NL,
                msText(s.composeMs()), msText(s.netMs()), msText(s.processMs())));
        sb.append(String.format("  请求队列 %d   连接复用率 %.1f%%" + NL,
                s.queueReqLen(), s.connReuse() * 100));

        List<TxStat> txs = s.transactions();
        if (!txs.isEmpty()) {
            sb.append("\n").append(transactionTable(txs));
        }
        String integrity = dataIntegrityLine(s);
        if (!integrity.isEmpty()) {
            sb.append(integrity);
        }
        return sb.toString();
    }

    /** 终局视图。 */
    public static String renderFinal(Snapshot s, List<SlaRow> slas) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n========== 压测结束 ==========\n");
        sb.append(String.format("总时长 %s   总迭代 %d   总错误率 %s" + NL,
                roundSeconds(s.elapsed()), s.iterations(),
                percentText(s.errorRate() * 100, s.errorTotal(), s.iterations())));
        sb.append(String.format("平均 TPS %.1f" + NL, s.tps()));
        // 引擎自身开销。过高说明脚本该优化，而不是 SUT 有问题。
        sb.append(String.format("引擎开销: 组装段 %sms / 处理段 %sms（占比过高说明脚本该优化）" + NL,
                msText(s.composeMs()), msText(s.processMs())));

        String tdm = tdmLine(s);
        if (!tdm.isEmpty()) {
            sb.append(tdm);
        }

        String errs = errorBreakdown(s.errorCounts());
        if (!errs.isEmpty()) {
            sb.append(errs);
        }

        List<TxStat> txs = s.transactions();
        if (!txs.isEmpty()) {
            sb.append("\n事务汇总:\n").append(transactionTable(txs));
        }

        String integrity = dataIntegrityLine(s);
        if (!integrity.isEmpty()) {
            sb.append(integrity);
        }

        if (slas != null && !slas.isEmpty()) {
            sb.append("\nSLA 判定:\n");
            for (SlaRow r : slas) {
                String status = r.insufficient() ? "数据不足"
                        : (r.passed() ? "达成" : "未达成");
                sb.append(String.format("  %-20s %s %s 实际 %s（%s）" + NL,
                        truncate(r.name(), 20), status, r.expected(),
                        r.actual(), r.metric()));
            }
        }
        return sb.toString();
    }

    // ---- 文本辅助（逐条对齐 Go 版） ----

    /**
     * 百分比：数值被精度吃掉时把分子分母一起显示。
     *
     * <p>错误量极少时 {@code %.2f} 会印成 0.00%，与"真的是 0"完全同形。
     * 高负载下 1/300 万也可能正是要查的问题。
     */
    static String percentText(double pct, int num, int den) {
        String s = String.format("%.2f%%", pct);
        if (pct > 0 && pct < 0.01) {
            s += String.format(" (%d/%d)", num, den);
        }
        return s;
    }

    /**
     * 毫秒值按量级选精度。
     *
     * <p>小于 10ms 用三位小数，否则两位：既不让小数字消失，
     * 也不让大数字带一堆无效位。0 单独显示"0"——
     * 印成 "0.000" 反而像"测到了但极小"。
     */
    static String msText(double v) {
        if (v == 0) {
            return "0";
        }
        if (v < 10) {
            return String.format("%.3f", v);
        }
        return String.format("%.2f", v);
    }

    /** 时长按秒取整（Go 侧是 Round(time.Second)）。 */
    static String roundSeconds(Duration d) {
        if (d == null) {
            return "0s";
        }
        long secs = Math.round(d.toMillis() / 1000.0);
        return secs + "s";
    }

    /** 截断到 n 个字符（Go 侧 truncateStr）。 */
    static String truncate(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n);
    }

    /** 事务汇总表。 */
    static String transactionTable(List<TxStat> txs) {
        StringBuilder sb = new StringBuilder();
        sb.append("  事务          次数   平均    P95    最大    失败" + NL);
        for (TxStat t : txs) {
            LatencyStat lat = t.latencyStat;
            sb.append(String.format("  %-12s %6d %6.0f %6.0f %7.0f %6d" + NL,
                    t.name, lat.count, lat.avgMs(),
                    lat.percentile(0.95), lat.maxMs, t.failed()));
        }
        return sb.toString();
    }

    /** 错误分类明细。没有错误时返回空串。 */
    static String errorBreakdown(Map<String, Integer> counts) {
        // 先按固定顺序挑出非零项（ok 不算），再决定要不要出标题行——
        // Go 侧也是这样：没有错误就整段不出现（包括标题）。
        List<Map.Entry<String, Integer>> rows = new ArrayList<>();
        for (String k : ErrKind.ALL) {
            Integer n = counts.get(k);
            if (n == null || n == 0 || ErrKind.OK.equals(k)) {
                continue;
            }
            rows.add(Map.entry(k, n));
        }
        if (rows.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("\n错误分类:" + NL);
        for (var r : rows) {
            sb.append(String.format("  %-18s %d" + NL, r.getKey(), r.getValue()));
        }
        return sb.toString();
    }

    /** TDM 取数诊断行。未用 TDM 时返回空串。 */
    static String tdmLine(Snapshot s) {
        if (s.tdmFetchTotal() <= 0 && s.tdmErrorTotal() <= 0) {
            return "";
        }
        return String.format("  TDM 取数 %d 次（失败 %d）  队列剩余 %d  取数延迟 %sms" + NL,
                s.tdmFetchTotal(), s.tdmErrorTotal(), s.tdmQueueDepth(),
                msText(s.tdmFetchLatencyMs()));
    }

    /**
     * 数据完整性声明。
     *
     * <p>docs/05：允许丢就必须让人知道丢了多少。
     * 没有丢时不显示这一行（那是常态，不必刷屏）。
     */
    static String dataIntegrityLine(Snapshot s) {
        if (s.dropped() <= 0 && s.ringWrapped() <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (s.dropped() > 0) {
            sb.append(String.format("数据缺口: sink 丢弃 %d 条" + NL, s.dropped()));
        }
        if (s.ringWrapped() > 0) {
            sb.append(String.format("数据缺口: 环形缓冲回绕 %d 次" + NL, s.ringWrapped()));
        }
        return sb.toString();
    }

    /** 从桶列表汇总出快照（终局用）。 */
    public static Snapshot snapshotOf(Bucket total, Duration elapsed,
                                     int dropped, int ringWrapped) {
        List<TxStat> txs = new ArrayList<>(total.tx.values());
        txs.sort((a, b) -> a.name.compareTo(b.name));
        return new Snapshot(elapsed, total.iterations.get(), total.errorRate(),
                total.errorTotal(), total.errorCounts(), txs,
                total.composeMs.avgMs(), total.netMs.avgMs(), total.processMs.avgMs(),
                total.queueReqLen.get(), total.connReuse(),
                total.tdm.fetchTotal, total.tdm.errorTotal, total.tdm.queueDepth,
                total.tdm.fetchLatency.avgMs(), dropped, ringWrapped);
    }

    /** 报表快照。 */
    public record Snapshot(Duration elapsed, int iterations, double errorRate,
                           int errorTotal, Map<String, Integer> errorCounts,
                           List<TxStat> transactions,
                           double composeMs, double netMs, double processMs,
                           int queueReqLen, double connReuse,
                           int tdmFetchTotal, int tdmErrorTotal, int tdmQueueDepth,
                           double tdmFetchLatencyMs,
                           int dropped, int ringWrapped) {

        /** 平均 TPS：总迭代 / 总时长。时长为 0 时给 0 而不是除零。 */
        public double tps() {
            // 纳秒换算成浮点秒,与 Go 侧 float64(s.Iterations)/s.Elapsed.Seconds() 对应。
            // 第一版用 getSeconds()(整数截断):一次 0.3 秒的短跑被算成 0 秒、
            // 平均 TPS 报 0,而 Go 侧照常给出 6726——两版比对当场抓出的口径分歧。
            if (elapsed == null || elapsed.isZero() || elapsed.isNegative()) {
                return 0;
            }
            return (double) iterations / (elapsed.toNanos() / 1e9);
    }
}
}
