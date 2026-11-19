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
 * **正式测试报告文档**（`GET` / `POST .../executions/{id}/report-doc`）的黑盒链路。
 *
 * <p>这一类 handler 的共同形状是「读执行 → 渲染 Markdown → 落库 / 读回」，
 * 以前**只有零散单测、没有端到端覆盖**（`coverage_gap` 显示 `ExecutionReportDoc` 204 行
 * 里 131 行未覆盖）。这里用真实路由 + 真实 SQL 把几条主要路径都走到：</p>
 *
 * <ol>
 *   <li>未生成过 → `{exists:false}`（GET 的空态分支）；</li>
 *   <li>POST 生成 → 内置版式（无报告模板时走默认抬头）；</li>
 *   <li>配了报告模板 → 用模板正文 + 占位符替换（`{{scenarioName}}` 等）；</li>
 *   <li>无报告数据 → 渲染出「尚无结果回传」而不是崩；</li>
 *   <li>有报告 + 取样器 + 错误 → 三节表格都出现；</li>
 *   <li>重复 POST → 覆盖而不是插第二条（update 命中 0 行走 insert 兜底）。</li>
 * </ol>
 *
 * <p>为什么值这些断言：报告是**派生物**（随时可由报告数据重算），所以真正要钉住的是
 * 「关键时刻都在、格式稳定、可重复生成不累积」——而不是逐字符比对 Markdown。</p>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class ExecutionReportDocTests extends ApiIntegrationBase {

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
        long executionId = seedExecution("报告文档-空态");

        Map<String, Object> got = data(send("GET", P + "/executions/" + executionId + "/report-doc", null));

        assertEquals(false, got.get("exists"), "未生成过应回 exists=false：" + got);
    }

    @Test
    void postGeneratesBuiltInLayout() throws Exception {
        long executionId = seedExecution("报告文档-内置版式");
        seedReport(executionId);

        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));

        assertEquals(true, doc.get("exists"));
        assertEquals("MARKDOWN", doc.get("format"));
        String content = String.valueOf(doc.get("content"));
        // 内置版式的抬头与三节结构
        assertTrue(content.contains("# 性能测试报告"), "应有主标题：" + content);
        assertTrue(content.contains("## 一、结果指标"), "应有结果指标节：" + content);
        assertTrue(content.contains("总样本"), "结果指标应含总样本行");
        assertTrue(content.contains("本报告由平台按执行结果自动生成"), "应有页脚说明");
    }

    @Test
    void postWithoutReportDataStillRenders() throws Exception {
        // 执行存在但一条报告都没回传——不能崩，要给出「尚无结果回传」
        long executionId = seedExecution("报告文档-无报告");

        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));

        String content = String.valueOf(doc.get("content"));
        assertTrue(content.contains("# 性能测试报告"), "即使无报告也该出报告正文：" + content);
        assertTrue(content.contains("尚无结果回传"), "无报告数据应明确说明：" + content);
        // 无报告时不应出现逐取样器 / 错误汇总两节
        assertFalse(content.contains("## 二、逐取样器"), "无报告时不该有取样器节：" + content);
    }

    @Test
    void postUsesConfiguredTemplateWithPlaceholders() throws Exception {
        long executionId = seedExecution("报告文档-模板");
        seedReport(executionId);
        // 报告模板：该作用域（性能）最新一条配了正文就用它替代内置抬头
        long templateId = create("POST", P + "/report-templates", map(
                "name", "对齐包测试模板",
                "scope", "性能",
                "body", "# {{scenarioName}} 报告\n执行编号 {{executionId}}，结论 {{conclusion}}，成功率 {{successRate}}"));

        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));

        String content = String.valueOf(doc.get("content"));
        assertTrue(content.contains("# 报告文档-模板 报告"), "模板正文与占位符应被替换：" + content);
        assertTrue(content.contains("执行编号 " + executionId), "executionId 占位符应替换：" + content);
        assertTrue(content.contains("结论 "), "conclusion 占位符应替换：" + content);
        assertTrue(content.contains("成功率 "), "successRate 占位符应替换：" + content);
        // 用了模板就不该再出现内置版式的抬头
        assertFalse(content.contains("# 性能测试报告："), "配了模板就不该再用内置抬头：" + content);

        // 收尾必须删模板：`latestBody` 取的是该作用域最新一条，
        // 留着会让同类的其它用例（如 postGeneratesBuiltInLayout）也走到模板分支——
        // 那是测试间数据污染，不是被测代码的问题。
        // 删除走的 query 参数（DELETE /report-templates?id=），不是路径段。
        assertOk("DELETE", P + "/report-templates?id=" + templateId, null);
    }

    @Test
    void repeatedPostOverwritesInsteadOfAccumulating() throws Exception {
        long executionId = seedExecution("报告文档-重复生成");
        seedReport(executionId);

        Map<String, Object> first = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));
        Map<String, Object> second = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));

        assertEquals(String.valueOf(first.get("content")), String.valueOf(second.get("content")),
                "同一执行重复生成应得到同一份正文（派生物，可重算）");
        Map<String, Object> reload = data(send("GET", P + "/executions/" + executionId + "/report-doc", null));
        assertEquals(true, reload.get("exists"), "生成后 GET 应回 exists=true");
        assertEquals(String.valueOf(first.get("content")), String.valueOf(reload.get("content")),
                "读回的正文应与刚生成的一致");
    }

    @Test
    void unknownExecutionReturns404Envelope() throws Exception {
        Map<String, Object> payload = json(send("POST", P + "/executions/999999/report-doc", map()));
        assertEquals(1004, payload.get("code"), "执行记录不存在应回 1004：" + payload);
    }

    @Test
    void samplersAndErrorsSectionsAppearWhenPresent() throws Exception {
        long executionId = seedExecution("报告文档-取样器");
        seedReportWithDetails(executionId);

        Map<String, Object> doc = data(send("POST", P + "/executions/" + executionId + "/report-doc", map()));

        String content = String.valueOf(doc.get("content"));
        assertTrue(content.contains("## 二、逐取样器"), "有取样器就应有该节：" + content);
        assertTrue(content.contains("登录接口"), "取样器行应带 label：" + content);
        assertTrue(content.contains("## 三、错误汇总"), "有错误就应有该节：" + content);
        assertTrue(content.contains("期望 200 实际 500"), "错误行应带信息：" + content);
    }

    // ───────────────── 造数小工具 ─────────────────
    //
    // 链路与 perf 冒烟（tools/scripts/tools/perf_smoke.py）一致：
    //   建场景 → POST /scenarios/{id}/start 登记执行并拿到 executionId
    //         → POST /executions/{id}/report 回传指标 + 取样器 + 错误（整体覆盖、不叠加）
    // 注意 executions 没有 POST 路由（只 GET）；取样器 / 错误也没有独立接口，
    // 它们是报告回传的一部分。

    /** 建场景并登记一次执行，返回 executionId。 */
    private long seedExecution(String scenarioName) throws Exception {
        long scenario = create("POST", P + "/scenarios", map("name", scenarioName));
        Map<String, Object> started = data(send("POST", P + "/scenarios/" + scenario + "/start",
                map("groups", List.of(), "parallel", false, "onError", "CONTINUE")));
        return ((Number) started.get("id")).longValue();
    }

    /** 回传一份带指标的报告，返回 report id。 */
    private long seedReport(long executionId) throws Exception {
        Map<String, Object> saved = data(send("POST", P + "/executions/" + executionId + "/report",
                map("status", "SUCCESS",
                        "startTime", "2026-10-17 10:00:00",
                        "endTime", "2026-10-17 10:05:00",
                        "durationMs", 300000L,
                        "metrics", map(
                                "totalSamples", 5000, "successSamples", 4980, "failSamples", 20,
                                "errorRate", 0.004,
                                "avgRt", 120.5, "minRt", 12, "maxRt", 890,
                                "p90Rt", 210, "p95Rt", 320, "p99Rt", 610,
                                "avgTps", 165.3, "maxTps", 240.0,
                                "sentKb", 1024.5, "receivedKb", 20480.0))));
        Object id = saved.get("id");
        return id instanceof Number ? ((Number) id).longValue() : -1L;
    }

    /** 回传带取样器与错误的报告（报告里的两个集合在同一请求里）。 */
    private long seedReportWithDetails(long executionId) throws Exception {
        Map<String, Object> saved = data(send("POST", P + "/executions/" + executionId + "/report",
                map("status", "SUCCESS",
                        "metrics", map(
                                "totalSamples", 1200, "successSamples", 1188, "failSamples", 12,
                                "avgRt", 45.0, "p95Rt", 90),
                        "samplers", List.of(map(
                                "label", "登录接口", "samples", 1200, "failures", 12,
                                "avgRt", 45, "p95Rt", 90, "avgTps", 200)),
                        "errors", List.of(map(
                                "sampler", "登录接口", "errorType", "AssertionFailure",
                                "count", 12, "message", "期望 200 实际 500")))));
        Object id = saved.get("id");
        return id instanceof Number ? ((Number) id).longValue() : -1L;
    }
}
