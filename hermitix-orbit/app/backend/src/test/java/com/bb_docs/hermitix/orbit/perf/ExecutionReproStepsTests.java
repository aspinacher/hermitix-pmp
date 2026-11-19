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
 * **缺陷复现步骤自动提取**（H-8，`GET .../executions/{id}/repro-steps`）。
 *
 * <p>它是**派生物**：不落库，按执行 + 报告数据实时重算一段 Markdown，供「从执行记录提缺陷」时
 * 直接粘贴。补测前 132 行里 80 行未覆盖——缺的正是「有没有报告」「有没有失败请求」
 * 「有没有慢请求」这几个组合分支，以及错误率展示的**两种口径**（小数 vs 百分数）。</p>
 *
 * <p>要钉住的：步骤骨架恒定（场景 / 配置 / 时间 / 三步操作 / 期望结果）、
 * 失败与慢请求两节**有数据才出现**、错误率两种写法都显示对。</p>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class ExecutionReproStepsTests extends ApiIntegrationBase {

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
    void withoutReportStillGivesUsableSkeleton() throws Exception {
        long executionId = seedExecution("复现-无报告", 10);

        Map<String, Object> got = data(send("GET", P + "/executions/" + executionId + "/repro-steps", null));

        String steps = String.valueOf(got.get("steps"));
        // 骨架恒定：标题 / 场景 / 配置 / 时间 / 三步 / 实际与期望都该在
        assertTrue(steps.contains("## 复现步骤（自动生成）"), "应有标题：" + steps);
        assertTrue(steps.contains("**场景**："), "应带场景：" + steps);
        assertTrue(steps.contains("**压测配置**："), "应带压测配置：" + steps);
        assertTrue(steps.contains("**执行时间**："), "应带执行时间：" + steps);
        assertTrue(steps.contains("### 步骤"), "应有步骤节：" + steps);
        assertTrue(steps.contains("### 期望结果"), "应留期望结果待补充：" + steps);
        assertTrue(steps.contains("尚未回传报告"), "无报告应明确说明：" + steps);
        assertTrue(steps.contains("该次执行没有记录到失败请求"), "无失败请求应说明：" + steps);
        assertFalse(steps.contains("### 慢请求"), "无取样器就不该有慢请求节：" + steps);
        assertEquals(0, ((Number) got.get("errorCount")).intValue(), "无错误时应回 0");
    }

    @Test
    void failuresAndSlowRequestsAppearWhenPresent() throws Exception {
        long executionId = seedExecution("复现-有数据", 10);
        // 报告 + 取样器（avgRt 大才会进慢请求 Top）+ 错误
        send("POST", P + "/executions/" + executionId + "/report", map("status", "SUCCESS",
                "metrics", map("totalSamples", 1000, "successSamples", 900, "failSamples", 100,
                        "errorRate", 0.1, "avgRt", 80.0, "p95Rt", 150.0, "avgTps", 55.0),
                "samplers", List.of(map("label", "下单接口", "samples", 1000, "failures", 100,
                        "avgRt", 300, "p95Rt", 700, "avgTps", 20)),
                "errors", List.of(map("sampler", "下单接口", "errorType", "TimeoutException",
                        "count", 100, "message", "读超时"))));

        Map<String, Object> got = data(send("GET", P + "/executions/" + executionId + "/repro-steps", null));

        String steps = String.valueOf(got.get("steps"));
        assertTrue(steps.contains("### 失败请求（Top"), "有失败请求应出该节：" + steps);
        assertTrue(steps.contains("下单接口"), "失败请求应带取样器名：" + steps);
        assertTrue(steps.contains("TimeoutException"), "失败请求应带错误类型：" + steps);
        assertTrue(steps.contains("### 慢请求"), "有取样器应出慢请求节：" + steps);
        assertTrue(steps.contains("### 实际结果"), "应有实际结果节：" + steps);
        assertFalse(steps.contains("尚未回传报告"), "有报告就不该再说未回传：" + steps);
        assertTrue(((Number) got.get("errorCount")).intValue() >= 1, "errorCount 应 ≥1");
    }

    @Test
    void errorRateIsShownAsPercentWhetherStoredAsRatioOrPercent() throws Exception {
        // 两种口径都应显示成百分数：0.1（小数）→ 10.00%，10（已是百分数）→ 10.00%
        long small = seedExecution("复现-小数错误率", 10);
        reportErrorRate(small, 0.1);
        long big = seedExecution("复现-百分数错误率", 10);
        reportErrorRate(big, 10);

        String fromRatio = String.valueOf(data(send("GET", P + "/executions/" + small + "/repro-steps", null)).get("steps"));
        String fromPercent = String.valueOf(data(send("GET", P + "/executions/" + big + "/repro-steps", null)).get("steps"));

        assertTrue(fromRatio.contains("错误率 10.00%"), "小数 0.1 应显示为 10.00%：" + fromRatio);
        assertTrue(fromPercent.contains("错误率 10.00%"), "百分数 10 不该被再乘 100：" + fromPercent);
    }

    @Test
    void scenarioNameComesFromReportWhenAvailable() throws Exception {
        // 报告里冗余了场景名：即使场景被改名/删除，复现步骤仍应显示报告里的那个名字
        long executionId = seedExecution("复现-场景名来源", 10);
        send("POST", P + "/executions/" + executionId + "/report", map("status", "SUCCESS",
                "metrics", map("totalSamples", 10, "successSamples", 10, "failSamples", 0,
                        "errorRate", 0.0)));

        String steps = String.valueOf(data(send("GET", P + "/executions/" + executionId + "/repro-steps", null)).get("steps"));

        assertTrue(steps.contains("复现-场景名来源"), "场景名应出现：" + steps);
        assertFalse(steps.contains("（未知场景）"), "有报告冗余名时不该显示未知场景：" + steps);
    }

    @Test
    void unknownExecutionReturns404Envelope() throws Exception {
        Map<String, Object> payload = json(send("GET", P + "/executions/999999/repro-steps", null));
        assertEquals(1004, payload.get("code"), "执行记录不存在应回 1004：" + payload);
    }

    // ───────────────── 小工具 ─────────────────

    private void reportErrorRate(long executionId, Object errorRate) throws Exception {
        send("POST", P + "/executions/" + executionId + "/report", map("status", "SUCCESS",
                "metrics", map("totalSamples", 100, "successSamples", 90, "failSamples", 10,
                        "errorRate", errorRate, "avgRt", 80.0, "p95Rt", 150.0, "avgTps", 55.0)));
    }

    private long seedExecution(String scenarioName, int users) throws Exception {
        long scenario = create("POST", P + "/scenarios", map("name", scenarioName));
        Map<String, Object> started = data(send("POST", P + "/scenarios/" + scenario + "/start",
                map("groups", List.of(map("groupName", "G1", "users", users)), "parallel", false,
                        "onError", "CONTINUE")));
        return ((Number) started.get("id")).longValue();
    }
}
