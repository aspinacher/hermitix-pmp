package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.ApiIntegrationBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **调优报告**（`GET` / `POST .../executions/{id}/tuning-report`）的规则分支覆盖。
 *
 * <p>这类代码是**确定性规则引擎**（错误率 / 响应时间 / 长尾 / 吞吐 / 主要错误各自一条规则），
 * 没有外部依赖、阈值写死——因此每条规则都该有一条用例钉住。补测前
 * `ExecutionTuningReport` 185 行里 111 行未覆盖，缺的正是这些规则分支。</p>
 *
 * <p>测试手法：用不同的**指标组合**去打同一个接口，断言生成的 Markdown 里
 * **出现了对应的瓶颈结论**。这样验的是「规则判定对不对」而不是「Markdown 长什么样」。</p>
 *
 * <p>阈值（与实现里的常量一一对应，改实现要同步改这里）：
 * <ul>
 *   <li>错误率 &gt; 5% → 「错误率偏高」；&gt; 1% 且 ≤ 5% → 「略高」；</li>
 *   <li>平均 RT &gt; 1000ms → 「平均响应偏高」；</li>
 *   <li>P95 &gt; 2000ms → 「P95 偏高」；</li>
 *   <li>P99 / P95 &gt; 3 → 「长尾明显」；</li>
 *   <li>并发 ≥ 50 且平均 TPS &lt; 并发 → 「吞吐偏低」；</li>
 *   <li>全不命中 → 「核心指标健康」。</li>
 * </ul>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class ExecutionTuningReportTests extends ApiIntegrationBase {

    private static final String P = "/api/v1/projects/pay/performance";

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void getReturnsNotExistsBeforeGeneration() throws Exception {
        long executionId = seedExecution("调优-空态", 10);

        Map<String, Object> got = data(send("GET", P + "/executions/" + executionId + "/tuning-report", null));

        assertEquals(false, got.get("exists"), "未生成过应回 exists=false：" + got);
    }

    @Test
    void withoutReportDataSaysNoResultYet() throws Exception {
        long executionId = seedExecution("调优-无报告", 10);

        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/tuning-report", map()));

        String content = String.valueOf(doc.get("content"));
        assertTrue(content.contains("尚无有效结果回传"), "无报告应明确说无法分析：" + content);
        assertTrue(content.contains("等执行机回传结果后再生成"), "应给出下一步建议：" + content);
    }

    @Test
    void healthyMetricsYieldHealthyConclusion() throws Exception {
        // 全部指标落在阈值之内 → 走「核心指标健康」
        long executionId = seedExecution("调优-健康", 10);
        reportMetrics(executionId, map("totalSamples", 5000, "successSamples", 4995, "failSamples", 5,
                "errorRate", 0.001, "avgRt", 80.0, "p95Rt", 150.0, "p99Rt", 220.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("核心指标健康"), "全绿应给健康结论：" + content);
        assertTrue(content.contains("瓶颈分析"), "应有瓶颈分析节：" + content);
        assertTrue(content.contains("调优建议"), "应有调优建议节：" + content);
    }

    @Test
    void highErrorRateIsFlagged() throws Exception {
        // 错误率 8% > 5% 阈值 → 「错误率偏高」
        long executionId = seedExecution("调优-高错误率", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 920, "failSamples", 80,
                "errorRate", 0.08, "avgRt", 80.0, "p95Rt", 150.0, "p99Rt", 220.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("错误率偏高"), "错误率超阈值应报警：" + content);
        assertTrue(content.contains("排查失败取样器的错误信息"), "应给对应建议：" + content);
    }

    @Test
    void slightlyHighErrorRateIsFlaggedSofter() throws Exception {
        // 错误率 3%（>1% 且 ≤5%）→ 走「略高」而不是「偏高」
        long executionId = seedExecution("调优-错误率略高", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 970, "failSamples", 30,
                "errorRate", 0.03, "avgRt", 80.0, "p95Rt", 150.0, "p99Rt", 220.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("略高"), "3% 应判为略高：" + content);
        assertFalse(content.contains("错误率偏高"), "3% 不该判为偏高：" + content);
    }

    @Test
    void slowAverageResponseIsFlagged() throws Exception {
        long executionId = seedExecution("调优-平均慢", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 1000, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 1500.0, "p95Rt", 1800.0, "p99Rt", 2100.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("平均响应偏高"), "平均 RT 超 1s 应报警：" + content);
        assertTrue(content.contains("DB 慢查询"), "应给下钻建议：" + content);
    }

    @Test
    void highP95IsFlagged() throws Exception {
        long executionId = seedExecution("调优-P95高", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 1000, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 300.0, "p95Rt", 2500.0, "p99Rt", 3000.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("P95 偏高"), "P95 超 2s 应报警：" + content);
        assertTrue(content.contains("线程池"), "应给连接池/线程池建议：" + content);
    }

    @Test
    void longTailIsFlaggedWhenP99FarAboveP95() throws Exception {
        // P99 6000 / P95 1500 = 4 > 3 → 「长尾明显」
        long executionId = seedExecution("调优-长尾", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 1000, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 400.0, "p95Rt", 1500.0, "p99Rt", 6000.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String content = generate(executionId);

        assertTrue(content.contains("长尾明显"), "P99/P95 超 3 倍应报长尾：" + content);
        assertTrue(content.contains("连接池耗尽"), "应给偶发慢请求建议：" + content);
    }

    @Test
    void lowThroughputUnderConcurrencyIsFlagged() throws Exception {
        // 并发 100，平均 TPS 40 < 100 → 「吞吐偏低」（并发 <50 时该规则不触发，故给 100）
        long executionId = seedExecution("调优-吞吐低", 100);
        reportMetrics(executionId, map("totalSamples", 400, "successSamples", 400, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 200.0, "p95Rt", 400.0, "p99Rt", 500.0,
                "avgTps", 40.0, "maxTps", 60.0));

        String content = generate(executionId);

        assertTrue(content.contains("吞吐偏低"), "吞吐低于并发应报警：" + content);
        assertTrue(content.contains("施压机自身"), "应提醒确认施压机未成瓶颈：" + content);
    }

    @Test
    void throughputRuleSkippedWhenConcurrencyBelowFifty() throws Exception {
        // 并发 10、TPS 5（<并发）但并发 <50 → **不触发**吞吐规则
        long executionId = seedExecution("调优-低并发不报警", 10);
        reportMetrics(executionId, map("totalSamples", 50, "successSamples", 50, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 200.0, "p95Rt", 400.0, "p99Rt", 500.0,
                "avgTps", 5.0, "maxTps", 8.0));

        String content = generate(executionId);

        assertFalse(content.contains("吞吐偏低"), "并发低于 50 不该报吞吐：" + content);
    }

    @Test
    void topErrorIsSurfacedInFindings() throws Exception {
        long executionId = seedExecution("调优-主要错误", 10);
        // errors 在**顶层**，不在 metrics 里（与 ExecutionReportSave 的入参约定一致）
        Map<String, Object> body = map("status", "SUCCESS",
                "metrics", map("totalSamples", 1000, "successSamples", 900, "failSamples", 100,
                        "errorRate", 0.1, "avgRt", 80.0, "p95Rt", 150.0, "p99Rt", 220.0,
                        "avgTps", 55.0, "maxTps", 90.0),
                "errors", List.of(map("sampler", "下单接口", "errorType", "TimeoutException",
                        "count", 100, "message", "读超时")));
        send("POST", P + "/executions/" + executionId + "/report", body);

        String content = generate(executionId);

        assertTrue(content.contains("主要错误来自"), "应把 top 错误带进结论：" + content);
        assertTrue(content.contains("下单接口"), "应带取样器名：" + content);
        assertTrue(content.contains("TimeoutException"), "应带错误类型：" + content);
    }

    @Test
    void repeatedPostOverwrites() throws Exception {
        long executionId = seedExecution("调优-重复生成", 10);
        reportMetrics(executionId, map("totalSamples", 1000, "successSamples", 1000, "failSamples", 0,
                "errorRate", 0.0, "avgRt", 80.0, "p95Rt", 150.0, "p99Rt", 220.0,
                "avgTps", 55.0, "maxTps", 90.0));

        String first = generate(executionId);
        String second = generate(executionId);

        assertEquals(first, second, "同一执行重复生成应一致（派生物）");
        Map<String, Object> reload = data(send("GET", P + "/executions/" + executionId + "/tuning-report", null));
        assertEquals(true, reload.get("exists"));
        assertEquals(first, reload.get("content"), "读回应与生成一致");
    }

    @Test
    void unknownExecutionReturns404Envelope() throws Exception {
        Map<String, Object> payload = json(send("POST", P + "/executions/999999/tuning-report", map()));
        assertEquals(1004, payload.get("code"), "执行记录不存在应回 1004：" + payload);
    }

    // ───────────────── 小工具 ─────────────────

    private String generate(long executionId) throws Exception {
        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/tuning-report", map()));
        return String.valueOf(doc.get("content"));
    }

    /** 建场景并登记执行；`users` 是并发数（吞吐规则的门槛）。 */
    private long seedExecution(String scenarioName, int users) throws Exception {
        long scenario = create("POST", P + "/scenarios", map("name", scenarioName));
        Map<String, Object> started = data(send("POST", P + "/scenarios/" + scenario + "/start",
                map("groups", List.of(map("groupName", "G1", "users", users)), "parallel", false,
                        "onError", "CONTINUE")));
        return ((Number) started.get("id")).longValue();
    }

    /** 回传一份只有指标的报告（取样器 / 错误为空）。 */
    private void reportMetrics(long executionId, Map<String, Object> metrics) throws Exception {
        report(executionId, map("metrics", metrics));
    }

    /**
     * 回传一份报告。`extras` 是**顶层**字段（status / metrics / errors …），
     * 与 {@code ExecutionReportSave} 的入参约定一致——取样器与错误都在顶层，
     * 不在 metrics 里。
     */
    private void report(long executionId, Map<String, Object> extras) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("status", "SUCCESS");
        body.putAll(extras);
        send("POST", P + "/executions/" + executionId + "/report", body);
    }
}
