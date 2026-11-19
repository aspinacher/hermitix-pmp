package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 监控指标注册表：按 (组, 交易) 累计、Prometheus 文本渲染、标签转义、进程级聚合快照。
 */
class MetricsTest {

    @Test
    @DisplayName("按接口累计：success/error 计数、直方图 _count/桶、进程在途、info 标签")
    void recordsPerInterface() {
        Metrics m = new Metrics("httpServer", "stub-a", "0.0.1");
        long a = m.begin();
        m.end(a, "g1", "t1", false);   // 成功
        long b = m.begin();
        m.end(b, "g1", "t1", true);    // 失败
        long c = m.begin();
        m.end(c, "g2", "t2", false);   // 另一接口

        String text = m.toPrometheus();
        String L1 = "mode=\"httpServer\",instance=\"stub-a\",group=\"g1\",transaction=\"t1\"";
        String L2 = "mode=\"httpServer\",instance=\"stub-a\",group=\"g2\",transaction=\"t2\"";

        assertTrue(text.contains("# TYPE hermitix_requests_total counter"), text);
        assertTrue(text.contains("hermitix_requests_total{" + L1 + ",outcome=\"success\"} 1"), text);
        assertTrue(text.contains("hermitix_requests_total{" + L1 + ",outcome=\"error\"} 1"), text);
        assertTrue(text.contains("hermitix_requests_total{" + L2 + ",outcome=\"success\"} 1"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_count{" + L1 + "} 2"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + L1 + ",le=\"+Inf\"} 2"), text);
        assertTrue(text.contains("hermitix_info{mode=\"httpServer\",instance=\"stub-a\",version=\"0.0.1\"} 1"), text);
        assertTrue(text.contains("hermitix_requests_in_flight{mode=\"httpServer\",instance=\"stub-a\"} 0"), text);
        assertTrue(text.contains("# TYPE hermitix_request_duration_seconds histogram"), text);
    }

    @Test
    @DisplayName("直方图桶累计：慢请求落到大桶，+Inf 桶 = 总数")
    void histogramBucketsCumulative() {
        Metrics m = new Metrics("tcpServer", "i", "v");
        // 用 recordJob 直接给定时长（微秒）：一次 1ms（≤0.005s）、一次 2s（>1s，落 2.5 桶）
        m.recordJob("g", "fast", 1_000, false);
        m.recordJob("g", "slow", 2_000_000, false);

        String text = m.toPrometheus();
        String Lf = "mode=\"tcpServer\",instance=\"i\",group=\"g\",transaction=\"fast\"";
        String Ls = "mode=\"tcpServer\",instance=\"i\",group=\"g\",transaction=\"slow\"";
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + Lf + ",le=\"0.005\"} 1"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + Lf + ",le=\"+Inf\"} 1"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + Ls + ",le=\"1\"} 0"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + Ls + ",le=\"2.5\"} 1"), text);
        assertTrue(text.contains("hermitix_request_duration_seconds_bucket{" + Ls + ",le=\"+Inf\"} 1"), text);
    }

    @Test
    @DisplayName("recordJob 记入指定 (组, 交易)")
    void recordJobCounts() {
        Metrics m = new Metrics("jobServer", "i", "v");
        m.recordJob("demo", "dailyReport", 5_000, false);
        assertTrue(m.toPrometheus().contains(
            "hermitix_requests_total{mode=\"jobServer\",instance=\"i\",group=\"demo\",transaction=\"dailyReport\",outcome=\"success\"} 1"),
            m.toPrometheus());
    }

    @Test
    @DisplayName("标签值转义：反斜杠 / 双引号 / 换行")
    void escapesLabelValues() {
        assertEquals("a\\\"b", Metrics.escape("a\"b"), "双引号");
        assertEquals("a\\\\b", Metrics.escape("a\\b"), "反斜杠");
        assertEquals("a\\nb", Metrics.escape("a\nb"), "换行");
        assertEquals("", Metrics.escape(null));
    }

    @Test
    @DisplayName("进程级聚合快照：键名契约 + 计数正确")
    void snapshotAggregates() {
        Metrics m = new Metrics("mqServer", "i", "v");
        long a = m.begin();
        m.end(a, "g", "t", false);
        long b = m.begin();
        m.end(b, "g", "t", true);

        Map<String, Object> s = m.snapshot();
        // 键名是对外契约（M05 起 faultCount 是新增键；其余五个键不变）
        assertEquals(java.util.Set.of("reqCount", "errCount", "faultCount", "latencySumUs", "inFlight", "lastRequestAtMs"),
            s.keySet(), "键名是对外契约");
        assertEquals(2L, s.get("reqCount"));
        assertEquals(1L, s.get("errCount"));
        assertEquals(0L, s.get("faultCount"), "未命中故障注入时为 0");
        assertEquals(0L, s.get("inFlight"));
        assertTrue((Long) s.get("lastRequestAtMs") > 0);
    }

    @Test
    @DisplayName("无请求时也暴露 info/uptime/in_flight")
    void emptyStillExposesProcessSeries() {
        Metrics m = new Metrics("warServer", "i", "v");
        String text = m.toPrometheus();
        assertTrue(text.contains("hermitix_info{"), text);
        assertTrue(text.contains("hermitix_uptime_seconds{"), text);
        assertTrue(text.contains("hermitix_requests_in_flight{" ), text);
        assertFalse(text.contains("hermitix_requests_total{"), "无接口序列时不该有 requests_total");
    }

    @Test
    @DisplayName("JVM 指标：内存/线程/GC 序列均暴露且值合法")
    void jvmMetricsExposed() {
        String text = new Metrics("httpServer", "i", "v").toPrometheus();

        // 内存：heap used/max 与 nonheap used（max 可能为 -1 未定义，断言序列存在即可）
        assertTrue(text.contains("# TYPE hermitix_jvm_memory_bytes gauge"), text);
        assertTrue(text.contains("hermitix_jvm_memory_bytes{mode=\"httpServer\",instance=\"i\",area=\"heap\",type=\"used\"} "), text);
        assertTrue(text.contains("hermitix_jvm_memory_bytes{mode=\"httpServer\",instance=\"i\",area=\"nonheap\",type=\"used\"} "), text);

        // 线程：当前数与峰值均应为正
        assertTrue(text.contains("# TYPE hermitix_jvm_threads gauge"), text);
        java.util.regex.Matcher cur = java.util.regex.Pattern.compile(
            "hermitix_jvm_threads\\{[^}]*state=\"current\"\\} (\\d+)").matcher(text);
        assertTrue(cur.find() && Long.parseLong(cur.group(1)) > 0, "线程当前数应为正: " + text);

        // GC：至少一条收集器序列（count 为非负数）
        assertTrue(text.contains("# TYPE hermitix_jvm_gc_total counter"), text);
        java.util.regex.Matcher gc = java.util.regex.Pattern.compile(
            "hermitix_jvm_gc_total\\{[^}]*kind=\"count\"\\} (\\d+)").matcher(text);
        assertTrue(gc.find() && Long.parseLong(gc.group(1)) >= 0, "GC count 应为非负: " + text);
    }

    @Test
    @DisplayName("脚本池三件套：绑定后才出，且热改线程数后即时反映（《06》§4）")
    void scriptPoolGauges() {
        Metrics m = new Metrics("httpServer", "pool-a", "0.0.1");
        // 未绑定：一项都不出（宁可没有，也不要恒 0 的假指标）
        String before = m.toPrometheus();
        assertFalse(before.contains("hermitix_script_pool_threads"),
            "未绑定池时不该出池指标（否则会被误读成「池是空的」）");

        ScriptExecutor pool = new ScriptExecutor(8, 1000, 30_000);
        m.setScriptPool(pool);
        String out = m.toPrometheus();
        // 用「键 + 值」两段断言，避开 Java 里一长串转义引号（易被工具改写坏）。
        assertTrue(out.contains("hermitix_script_pool_threads{mode=\"httpServer\",instance=\"pool-a\"} 8"),
            "应出线程数 8，实得:\n" + out);
        assertTrue(out.contains("hermitix_script_pool_queued{"), "应出排队数");
        assertTrue(out.contains("hermitix_script_pool_in_flight{"), "应出在途数");

        // 运行期热改 → 指标即时跟上（这才是「可观测」的意义）
        pool.applyLimits(24, 30_000);
        String after = m.toPrometheus();
        assertTrue(after.contains("hermitix_script_pool_threads{mode=\"httpServer\",instance=\"pool-a\"} 24"),
            "热改 8→24 后指标应立即反映，实得:\n" + after);
        pool.shutdown();
    }
}