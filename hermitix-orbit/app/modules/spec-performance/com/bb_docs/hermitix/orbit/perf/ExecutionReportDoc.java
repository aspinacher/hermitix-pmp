package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **正式测试报告**（`GET` / `POST .../executions/{id}/report-doc`，`view` / `manage`）。
 *
 * <p>`POST` 按该次执行的报告数据**重新生成**一份 Markdown 报告并覆盖存库（`perf_report_doc`，一次执行一份）；
 * `GET` 读回（未生成过返回 `{exists:false}`）。报告是**派生物**——封面信息 / 结论 / 结果指标 / 逐取样器 / 错误汇总，
 * 随时可由报告数据重算，所以正文直接存库、导出时前端下载 `.md`，不走文件存储。</p>
 */
public class ExecutionReportDoc implements ApiHandler {

    private static final Map<String, String> CONCLUSION_LABEL = Map.of(
            "PENDING", "待定", "PASS", "通过", "FAIL", "不通过", "IGNORED", "忽略");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getRaw"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        if (!"POST".equals(method)) {
            Map<String, Object> row = ctx.db.one(
                    ctx.sql("spec-performance.reportDoc.get"),
                    Arrays.asList(executionId));
            if (row == null) {
                return ctx.ok(Map.of("exists", false));
            }
            Map<String, Object> result = new LinkedHashMap<>(row);
            result.put("exists", true);
            return ctx.ok(result);
        }

        String content = build(ctx, execution, executionId);
        String now = ctx.now();
        int updated = ctx.db.execute(
                ctx.sql("spec-performance.reportDoc.update"),
                Arrays.asList("MARKDOWN", content, now, executionId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.reportDoc.insert"),
                    Arrays.asList(executionId, "MARKDOWN", content, now, now));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exists", true);
        result.put("format", "MARKDOWN");
        result.put("content", content);
        result.put("updateTime", now);
        return ctx.ok(result);
    }

    private static String build(ScriptContext ctx, Map<String, Object> execution, long executionId) {
        Long scenarioId = PerfSupport.asLong(execution.get("scenario_id"));
        String scenarioName = null;
        if (scenarioId != null) {
            Map<String, Object> scenario = ctx.db.one(
                    ctx.sql("spec-performance.scenario.name"), Arrays.asList(scenarioId));
            if (scenario != null && scenario.get("name") != null) {
                scenarioName = scenario.get("name").toString();
            }
        }
        Map<String, Object> report = ctx.db.one(
                ctx.sql("spec-performance.report.latestAll"), Arrays.asList(executionId));
        Map<String, Object> conclusion = ctx.db.one(
                ctx.sql("spec-performance.conclusion.stateNote"), Arrays.asList(executionId));

        StringBuilder md = new StringBuilder();
        // 报告模板（需求 29-3）：该作用域最新一条若配了正文，就用它（占位符替换）替代内置版式的抬头
        Map<String, Object> template = ctx.db.one(
                ctx.sql("spec-performance.reportTemplate.latestBody"), Arrays.asList("性能"));
        String templateBody = template == null || template.get("body") == null ? "" : template.get("body").toString().trim();
        if (!templateBody.isEmpty()) {
            md.append(substitute(templateBody, scenarioName, scenarioId, executionId, execution, conclusion, report))
                    .append("\n\n");
        } else {
            md.append("# 性能测试报告：").append(scenarioName == null ? "场景 #" + scenarioId : scenarioName).append("\n\n");
            md.append("- 执行编号：#").append(executionId).append("\n");
            md.append("- 执行人：").append(value(execution.get("operator"))).append("\n");
            md.append("- 并发：").append(value(execution.get("users"))).append("\n");
            md.append("- 开始 / 结束：").append(value(execution.get("start_time"))).append(" → ")
                    .append(value(execution.get("end_time"))).append("\n");
            md.append("- 状态：").append(value(execution.get("status"))).append("\n");
            String state = conclusion == null ? "PENDING" : String.valueOf(conclusion.get("state"));
            md.append("- 结论：**").append(CONCLUSION_LABEL.getOrDefault(state, state)).append("**");
            if (conclusion != null && conclusion.get("note") != null) {
                md.append("（").append(conclusion.get("note")).append("）");
            }
            md.append("\n\n");
        }

        md.append("## 一、结果指标\n\n");
        if (report == null) {
            md.append("> 尚无结果回传。\n\n");
        } else {
            md.append("| 指标 | 值 |\n| --- | --- |\n");
            row(md, "总样本", value(report.get("total_samples")));
            row(md, "成功 / 失败", value(report.get("success_samples")) + " / " + value(report.get("fail_samples")));
            row(md, "成功率", rate(report.get("error_rate")));
            row(md, "平均 / 最小 / 最大 RT",
                    ms(report.get("avg_rt")) + " / " + ms(report.get("min_rt")) + " / " + ms(report.get("max_rt")));
            row(md, "P90 / P95 / P99",
                    ms(report.get("p90_rt")) + " / " + ms(report.get("p95_rt")) + " / " + ms(report.get("p99_rt")));
            row(md, "平均 / 峰值 TPS", tps(report.get("avg_tps")) + " / " + tps(report.get("max_tps")));
            row(md, "发送 / 接收", kb(report.get("sent_kb")) + " / " + kb(report.get("received_kb")));
            md.append("\n");
        }

        if (report != null) {
            Long reportId = PerfSupport.asLong(report.get("id"));
            List<Map<String, Object>> samplers = reportId == null ? List.of() : ctx.db.list(
                    ctx.sql("spec-performance.reportSampler.listForDoc"),
                    Arrays.asList(reportId));
            if (!samplers.isEmpty()) {
                md.append("## 二、逐取样器\n\n| 取样器 | 样本 | 失败 | 平均RT | P95 | TPS |\n| --- | --- | --- | --- | --- | --- |\n");
                for (Map<String, Object> sampler : samplers) {
                    md.append("| ").append(value(sampler.get("label"))).append(" | ").append(value(sampler.get("samples")))
                            .append(" | ").append(value(sampler.get("failures"))).append(" | ").append(ms(sampler.get("avgRt")))
                            .append(" | ").append(ms(sampler.get("p95Rt"))).append(" | ").append(tps(sampler.get("avgTps")))
                            .append(" |\n");
                }
                md.append("\n");
            }
            List<Map<String, Object>> errors = reportId == null ? List.of() : ctx.db.list(
                    ctx.sql("spec-performance.reportError.listForDoc"),
                    Arrays.asList(reportId));
            if (!errors.isEmpty()) {
                md.append("## 三、错误汇总\n\n| 取样器 | 类型 | 次数 | 信息 |\n| --- | --- | --- | --- |\n");
                for (Map<String, Object> error : errors) {
                    md.append("| ").append(value(error.get("sampler"))).append(" | ").append(value(error.get("errorType")))
                            .append(" | ").append(value(error.get("count"))).append(" | ").append(value(error.get("message")))
                            .append(" |\n");
                }
                md.append("\n");
            }
        }
        md.append("---\n\n> 本报告由平台按执行结果自动生成（Markdown）。\n");
        return md.toString();
    }

    private static void row(StringBuilder md, String key, String value) {
        md.append("| ").append(key).append(" | ").append(value).append(" |\n");
    }

    /** 报告模板占位符替换：`{{key}}` → 值。 */
    private static String substitute(String body, String scenarioName, Long scenarioId, long executionId,
            Map<String, Object> execution, Map<String, Object> conclusion, Map<String, Object> report) {
        String state = conclusion == null ? "PENDING" : String.valueOf(conclusion.get("state"));
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("scenarioName", scenarioName == null ? "—" : scenarioName);
        vars.put("scenarioId", scenarioId == null ? "" : String.valueOf(scenarioId));
        vars.put("executionId", String.valueOf(executionId));
        vars.put("status", value(execution.get("status")));
        vars.put("conclusion", CONCLUSION_LABEL.getOrDefault(state, state));
        vars.put("totalSamples", report == null ? "—" : value(report.get("total_samples")));
        vars.put("successRate", report == null ? "—" : rate(report.get("error_rate")));
        vars.put("avgRt", report == null ? "—" : ms(report.get("avg_rt")));
        vars.put("p95Rt", report == null ? "—" : ms(report.get("p95_rt")));
        vars.put("avgTps", report == null ? "—" : tps(report.get("avg_tps")));
        String out = body;
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            out = out.replace("{{" + entry.getKey() + "}}", entry.getValue());
        }
        return out;
    }

    private static String value(Object raw) {
        return raw == null ? "—" : raw.toString();
    }

    private static String rate(Object raw) {
        Double value = PerfSupport.asDouble(raw);
        return value == null ? "—" : String.format(Locale.ROOT, "%.2f%%", (1 - value) * 100);
    }

    private static String ms(Object raw) {
        Double value = PerfSupport.asDouble(raw);
        return value == null ? "—" : value + "ms";
    }

    private static String tps(Object raw) {
        Double value = PerfSupport.asDouble(raw);
        return value == null ? "—" : String.format(Locale.ROOT, "%.2f", value);
    }

    private static String kb(Object raw) {
        Double value = PerfSupport.asDouble(raw);
        return value == null ? "—" : String.format(Locale.ROOT, "%.1fKB", value);
    }
}
