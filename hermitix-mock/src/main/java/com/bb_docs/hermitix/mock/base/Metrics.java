package com.bb_docs.hermitix.mock.server.base;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程级监控指标注册表：按**接口（交易组 + 交易）**维度累计请求数 / 错误数 / 响应时间直方图 / 在途数，
 * 并以 **Prometheus 文本格式**暴露（拉取式）。
 *
 * <p>为什么是累计量：与 Prometheus 计数器一致——**只累加，速率交给采集端按窗口求导**
 * （TPS = {@code rate(hermitix_requests_total[1m])}，成功率 = {@code rate(...outcome="success")/rate(...)}，
 * 平均响应时间 = {@code _sum / _count}，百分位由 {@code _bucket} 求）。
 *
 * <p>标签：进程级 {@code mode} + {@code instance}（定位具体挡板实例，见 {@link #instance()}），
 * 接口级再叠加 {@code group} + {@code transaction}。标签基数有界（= 交易数 × outcome），
 * **不含**每请求的高基数字段（URL / clientIP）。
 *
 * <p>热路径只用 {@code AtomicLong} 累加：无锁、零分配；即便脚本执行很慢，这里也只是一次加法。
 */
public final class Metrics {

    /** 响应时间直方图的桶上界（秒）；外加一个 {@code +Inf} 桶兜底。 */
    static final double[] HISTOGRAM_BUCKETS = {
        0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10
    };

    private final String mode;
    private final String instance;
    private final String version;
    private final long startedNanos = System.nanoTime();

    /** 脚本业务池（供 `/metrics` 出 `hermitix_script_pool_*` 三件套，《06》§4）。
     *  **可为 null**：无脚本池的模式（job/war）或尚未建池时不输出这三项。*/
    private volatile ScriptExecutor scriptPool;

    /** group -> (transaction -> 该接口的累计序列)。二级 Map 免去每请求拼字符串键的开销。 */
    private final Map<String, Map<String, Series>> series = new ConcurrentHashMap<>();

    // 进程级聚合（跨接口）
    private final AtomicLong procRequests = new AtomicLong();
    private final AtomicLong procErrors = new AtomicLong();
    private final AtomicLong procLatencySumUs = new AtomicLong();
    private final AtomicLong procInFlight = new AtomicLong();
    private final AtomicLong procFaults = new AtomicLong();
    private final AtomicLong lastRequestAtMs = new AtomicLong();

    public Metrics(String mode, String instance, String version) {
        this.mode = mode != null ? mode : "";
        this.instance = instance != null && !instance.isBlank() ? instance : "unknown";
        this.version = version != null ? version : "";
    }

    /** 绑定脚本业务池：`/metrics` 据此出池三件套（不绑定就不出，见字段注释）。 */
    public void setScriptPool(ScriptExecutor pool) {
        this.scriptPool = pool;
    }

    /** 请求开始：进程在途 +1，返回起始纳秒（供 {@link #end} 计时）。 */
    public long begin() {
        procInFlight.incrementAndGet();
        return System.nanoTime();
    }

    /**
     * 请求结束：进程在途 -1，并按 {@code (group, transaction)} 记一次。
     *
     * @param group     交易组名；未匹配交易时传 {@code ""}（计入空组序列）
     * @param tx        交易/接口名；未匹配时传 {@code ""}
     * @param failed    本次是否失败（HTTP 状态码 ≥ 400、TCP/MQ 无匹配或脚本异常等）
     */
    public void end(long startNanos, String group, String tx, boolean failed) {
        long micros = Math.max(0, (System.nanoTime() - startNanos) / 1000);
        procInFlight.decrementAndGet();
        record(group, tx, micros, failed);
    }

    /** JOB 无 begin/end 跨度：直接按 {@code (group, transaction)} 记一次（耗时微秒）。 */
    public void recordJob(String group, String tx, long durationMicros, boolean failed) {
        record(group, tx, Math.max(0, durationMicros), failed);
    }

    /**
     * 故障注入命中（M05）：按 {@code (group, transaction)} 记一次。
     *
     * <p>`/metrics` 出 {@code hermitix_fault_injected_total}（**仅对命中过的交易输出**——
     * 未用故障注入的交易不出现该序列，宁缺勿假）；`/status` 的 {@code faultCount} 为进程级累计。
     */
    public void recordFault(String group, String tx) {
        procFaults.incrementAndGet();
        String g = group != null ? group : "";
        String t = tx != null ? tx : "";
        series.computeIfAbsent(g, k -> new ConcurrentHashMap<>())
              .computeIfAbsent(t, k -> new Series()).faults.incrementAndGet();
    }

    /** 进程级累计故障注入次数。 */
    public long faults() {
        return procFaults.get();
    }

    /**
     * 遗忘某交易组的指标序列（交易组被卸载/删除时调用）。
     *
     * <p>否则该组的 {@code (group, transaction)} 序列会**永久残留**在 {@code /metrics} 输出里：
     * 反复替换交易组会持续累积出僵尸序列（Prometheus 侧拉到的指标永不消失），且本进程内存缓增。
     * 累加型指标丢历史可接受——组已不存在，其时间序列本就没有意义。
     */
    public void forgetGroup(String group) {
        if (group == null) {
            return;
        }
        series.remove(group);
    }

    private void record(String group, String tx, long micros, boolean failed) {
        String g = group != null ? group : "";
        String t = tx != null ? tx : "";
        Series s = series.computeIfAbsent(g, k -> new ConcurrentHashMap<>())
                         .computeIfAbsent(t, k -> new Series());
        s.requests.incrementAndGet();
        if (failed) {
            s.errors.incrementAndGet();
        }
        s.latencySumUs.addAndGet(micros);
        s.observe(micros / 1_000_000.0);

        procRequests.incrementAndGet();
        if (failed) {
            procErrors.incrementAndGet();
        }
        procLatencySumUs.addAndGet(micros);
        lastRequestAtMs.set(System.currentTimeMillis());
    }

    public String mode() {
        return mode;
    }

    public String instance() {
        return instance;
    }

    /** 进程级累计请求数。 */
    public long requests() {
        return procRequests.get();
    }

    /** 进程级累计失败数。 */
    public long errors() {
        return procErrors.get();
    }

    /** 进程级累计耗时（微秒）。 */
    public long latencySumUs() {
        return procLatencySumUs.get();
    }

    /** 进程级当前在途数。 */
    public long inFlight() {
        return procInFlight.get();
    }

    /** 最近一次请求的时间戳（毫秒）。 */
    public long lastRequestAt() {
        return lastRequestAtMs.get();
    }

    /**
     * 进程级聚合快照：键名是对外契约（{@code reqCount} / {@code errCount} / {@code latencySumUs} /
     * {@code inFlight} / {@code lastRequestAtMs}），供 {@code /status} 消费。
     */
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reqCount", procRequests.get());
        m.put("errCount", procErrors.get());
        m.put("faultCount", procFaults.get());
        m.put("latencySumUs", procLatencySumUs.get());
        m.put("inFlight", procInFlight.get());
        m.put("lastRequestAtMs", lastRequestAtMs.get());
        return m;
    }

    /** 渲染为 Prometheus 文本格式（text/plain; version=0.0.4）。 */
    public String toPrometheus() {
        StringBuilder sb = new StringBuilder(1024);
        String base = "mode=\"" + escape(mode) + "\",instance=\"" + escape(instance) + "\"";

        // 逐接口序列（按 group / transaction 排序，输出确定）
        List<String> groups = new ArrayList<>(series.keySet());
        java.util.Collections.sort(groups);
        for (String group : groups) {
            Map<String, Series> byTx = series.get(group);
            if (byTx == null) {
                continue;
            }
            List<String> txs = new ArrayList<>(byTx.keySet());
            java.util.Collections.sort(txs);
            for (String tx : txs) {
                Series s = byTx.get(tx);
                String labels = base + ",group=\"" + escape(group) + "\",transaction=\"" + escape(tx) + "\"";

                sb.append("# HELP hermitix_requests_total 挡板请求总数（按接口与结果；TPS = rate()）\n");
                sb.append("# TYPE hermitix_requests_total counter\n");
                long total = s.requests.get();
                long errors = s.errors.get();
                sb.append("hermitix_requests_total{").append(labels).append(",outcome=\"success\"} ")
                    .append(total - errors).append('\n');
                sb.append("hermitix_requests_total{").append(labels).append(",outcome=\"error\"} ")
                    .append(errors).append('\n');

                // 故障注入序列：仅对命中过的交易输出（恒 0 的假指标比缺序列更误导）
                if (s.faults.get() > 0) {
                    sb.append("# HELP hermitix_fault_injected_total 故障注入命中次数（M05，按接口）\n");
                    sb.append("# TYPE hermitix_fault_injected_total counter\n");
                    sb.append("hermitix_fault_injected_total{").append(labels).append("} ")
                        .append(s.faults.get()).append('\n');
                }

                appendHistogram(sb, s, labels);
            }
        }

        // 进程级
        sb.append("# HELP hermitix_requests_in_flight 进程当前在途请求数\n");
        sb.append("# TYPE hermitix_requests_in_flight gauge\n");
        sb.append("hermitix_requests_in_flight{").append(base).append("} ")
            .append(procInFlight.get()).append('\n');

        sb.append("# HELP hermitix_info 挡板实例元信息（恒为 1）\n");
        sb.append("# TYPE hermitix_info gauge\n");
        sb.append("hermitix_info{").append(base).append(",version=\"").append(escape(version)).append("\"} 1\n");

        sb.append("# HELP hermitix_uptime_seconds 进程运行时长（秒）\n");
        sb.append("# TYPE hermitix_uptime_seconds gauge\n");
        sb.append("hermitix_uptime_seconds{").append(base).append("} ")
            .append(seconds(System.nanoTime() - startedNanos)).append('\n');

        appendJvmMetrics(sb, base);
        appendScriptPoolMetrics(sb, base);

        return sb.toString();
    }

    /**
     * 脚本业务池三件套（《06》§4）：**调完池参数能立刻看见效果**——这是「可观测」那一半。
     *
     * <p>未绑定池（无脚本池的模式 / 池还没建）时**一项都不输出**：宁可没有，也不要出一个
     * 恒为 0 的假指标（那会让人误以为"池是空的"而非"这里没有池"）。
     */
    private void appendScriptPoolMetrics(StringBuilder sb, String base) {
        ScriptExecutor pool = scriptPool;
        if (pool == null) {
            return;
        }
        int[] snap = pool.poolSnapshot();
        sb.append("# HELP hermitix_script_pool_threads 脚本业务池线程数（运行期热改后即时反映，见《06》§2.1）\n");
        sb.append("# TYPE hermitix_script_pool_threads gauge\n");
        sb.append("hermitix_script_pool_threads{").append(base).append("} ").append(snap[0]).append('\n');

        sb.append("# HELP hermitix_script_pool_queued 队列中等待执行的脚本任务数（满 → 新请求回 503）\n");
        sb.append("# TYPE hermitix_script_pool_queued gauge\n");
        sb.append("hermitix_script_pool_queued{").append(base).append("} ").append(snap[1]).append('\n');

        sb.append("# HELP hermitix_script_pool_in_flight 正在执行的脚本数（活跃工作线程）\n");
        sb.append("# TYPE hermitix_script_pool_in_flight gauge\n");
        sb.append("hermitix_script_pool_in_flight{").append(base).append("} ").append(snap[2]).append('\n');
    }

    /** JVM 基础指标（内存/线程/GC）：JDK 内置 MXBean 采集，零额外依赖，采集端可看进程健康度。 */
    private static void appendJvmMetrics(StringBuilder sb, String base) {
        // ===== 堆/非堆内存（字节）=====
        MemoryMXBean mem = ManagementFactory.getMemoryMXBean();
        sb.append("# HELP hermitix_jvm_memory_bytes JVM 内存使用（area=heap|nonheap × type=used|max，字节；max 为 -1 表示未设上限）\n");
        sb.append("# TYPE hermitix_jvm_memory_bytes gauge\n");
        sb.append("hermitix_jvm_memory_bytes{").append(base).append(",area=\"heap\",type=\"used\"} ")
            .append(mem.getHeapMemoryUsage().getUsed()).append('\n');
        sb.append("hermitix_jvm_memory_bytes{").append(base).append(",area=\"heap\",type=\"max\"} ")
            .append(mem.getHeapMemoryUsage().getMax()).append('\n');
        sb.append("hermitix_jvm_memory_bytes{").append(base).append(",area=\"nonheap\",type=\"used\"} ")
            .append(mem.getNonHeapMemoryUsage().getUsed()).append('\n');

        // ===== 线程数 =====
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        sb.append("# HELP hermitix_jvm_threads JVM 线程数（当前/峰值）\n");
        sb.append("# TYPE hermitix_jvm_threads gauge\n");
        sb.append("hermitix_jvm_threads{").append(base).append(",state=\"current\"} ")
            .append(threads.getThreadCount()).append('\n');
        sb.append("hermitix_jvm_threads{").append(base).append(",state=\"peak\"} ")
            .append(threads.getPeakThreadCount()).append('\n');

        // ===== GC 次数与耗时（按收集器名分序列）=====
        // time 输出**秒**（Prometheus 惯例：counter 用基础单位）——否则 rate() 求导后单位是
        // 「毫秒/秒」，跨指标换算易错。MXBean 给的是毫秒，除以 1000 转换。
        sb.append("# HELP hermitix_jvm_gc_total JVM GC 累计（按收集器；count=次数、time_seconds=总耗时秒）\n");
        sb.append("# TYPE hermitix_jvm_gc_total counter\n");
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            String labels = base + ",gc=\"" + escape(gc.getName()) + "\"";
            long count = gc.getCollectionCount();
            long time = gc.getCollectionTime();
            sb.append("hermitix_jvm_gc_total{").append(labels).append(",kind=\"count\"} ")
                .append(count < 0 ? 0 : count).append('\n');
            sb.append("hermitix_jvm_gc_total{").append(labels).append(",kind=\"time_seconds\"} ")
                .append(secondsFromMillis(time < 0 ? 0 : time)).append('\n');
        }
    }

    /** 毫秒 → 秒（保留 3 位小数，即毫秒精度）。 */
    private static String secondsFromMillis(long ms) {
        return String.valueOf(Math.round(ms) / 1000.0);
    }

    private static void appendHistogram(StringBuilder sb, Series s, String labels) {
        sb.append("# HELP hermitix_request_duration_seconds 挡板响应时间（秒；_bucket 求百分位）\n");
        sb.append("# TYPE hermitix_request_duration_seconds histogram\n");
        long cumulative = 0;
        for (int i = 0; i < HISTOGRAM_BUCKETS.length; i++) {
            cumulative += s.buckets[i].get();
            sb.append("hermitix_request_duration_seconds_bucket{").append(labels)
                .append(",le=\"").append(fmtBucket(HISTOGRAM_BUCKETS[i])).append("\"} ").append(cumulative).append('\n');
        }
        cumulative += s.buckets[HISTOGRAM_BUCKETS.length].get();   // +Inf 桶
        sb.append("hermitix_request_duration_seconds_bucket{").append(labels)
            .append(",le=\"+Inf\"} ").append(cumulative).append('\n');
        sb.append("hermitix_request_duration_seconds_sum{").append(labels).append("} ")
            .append(seconds(s.latencySumUs.get() * 1000L)).append('\n');
        sb.append("hermitix_request_duration_seconds_count{").append(labels).append("} ")
            .append(s.requests.get()).append('\n');
    }

    /** 纳秒 → 秒的十进制字符串（保留到微秒精度）。 */
    private static String seconds(long nanos) {
        return String.valueOf(Math.round(nanos / 1000.0) / 1_000_000.0);
    }

    /** 桶上界渲染：整数去掉多余的 `.0`（Prometheus 的 {@code le} 两种写法都接受）。 */
    private static String fmtBucket(double v) {
        if (v == Math.floor(v) && !Double.isInfinite(v)) {
            return String.valueOf((long) v);
        }
        return String.valueOf(v);
    }

    /** Prometheus 标签值转义：反斜杠、双引号、换行。 */
    static String escape(String v) {
        if (v == null) {
            return "";
        }
        return v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    /** 单个接口的累计序列。 */
    private static final class Series {
        final AtomicLong requests = new AtomicLong();
        final AtomicLong errors = new AtomicLong();
        final AtomicLong latencySumUs = new AtomicLong();
        /** 故障注入命中数（M05）：>0 才输出序列。 */
        final AtomicLong faults = new AtomicLong();
        /** 非累计的桶计数：下标 0..N-1 为有限桶，最后一位为 +Inf 桶。 */
        final AtomicLong[] buckets = new AtomicLong[HISTOGRAM_BUCKETS.length + 1];

        Series() {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = new AtomicLong();
            }
        }

        void observe(double seconds) {
            for (int i = 0; i < HISTOGRAM_BUCKETS.length; i++) {
                if (seconds <= HISTOGRAM_BUCKETS[i]) {
                    buckets[i].incrementAndGet();
                    return;
                }
            }
            buckets[HISTOGRAM_BUCKETS.length].incrementAndGet();   // +Inf 桶
        }
    }
}
