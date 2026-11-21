package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **缺陷复现步骤自动提取**（H-8）：`GET .../executions/{id}/repro-steps`（需 `scenario:view`）。
 *
 * <p>从该次执行**自己的数据**（`perf_execution` + 场景名 + `perf_report` 聚合与逐取样器 + `perf_report_error`）
 * 生成一段 Markdown「复现步骤」——压测配置、失败请求 Top N、慢请求 Top 3、实际结果，供「从执行记录提缺陷」时
 * 直接粘贴。**是派生物**：不落库，随报告数据实时重算（无报告时给「尚未回传报告」的骨架）。</p>
 *
 * <p>只读本插件自己的表——不跨插件读缺陷库（跨插件耦合只走事件）。</p>
 */
public class ExecutionReproSteps implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getRepro"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        Map<String, Object> report = ctx.db.one(
                ctx.sql("spec-performance.report.repro"), Arrays.asList(executionId));
        List<Map<String, Object>> errors = report == null ? List.of() : ctx.db.list(
                ctx.sql("spec-performance.reportError.reproTop"),
                Arrays.asList(report.get("id")));
        List<Map<String, Object>> slow = report == null ? List.of() : ctx.db.list(
                ctx.sql("spec-performance.reportSampler.slowTop"),
                Arrays.asList(report.get("id")));

        StringBuilder md = new StringBuilder();
        md.append("## 复现步骤（自动生成）\n\n");
        md.append("**场景**：").append(scenarioName(ctx, execution, report))
                .append("　**执行**：#").append(executionId)
                .append("　**状态**：").append(String.valueOf(execution.get("status"))).append("\n\n");
        md.append("**压测配置**：").append(valueOr(execution.get("users"), "?"))
                .append(" 并发 × ").append(valueOr(execution.get("durationSec"), "?"))
                .append(" 秒\n\n");
        md.append("**执行时间**：").append(valueOr(execution.get("startTime"), "—"))
                .append(" → ").append(valueOr(execution.get("endTime"), "—")).append("\n\n");

        md.append("### 步骤\n");
        md.append("1. 进入「测试场景 › ").append(scenarioName(ctx, execution, report))
                .append("」，确认脚本与执行时一致。\n");
        md.append("2. 用同样配置发起执行：").append(valueOr(execution.get("users"), "?"))
                .append(" 并发、持续 ").append(valueOr(execution.get("durationSec"), "?"))
                .append(" 秒（或直接点「执行」）。\n");
        md.append("3. 观察下列失败 / 慢请求是否复现。\n\n");

        if (errors.isEmpty()) {
            md.append("### 失败请求\n（该次执行没有记录到失败请求）\n\n");
        } else {
            md.append("### 失败请求（Top ").append(errors.size()).append("）\n");
            md.append("| 请求 | 错误类型 | 次数 | 首次 |\n|---|---|---|---|\n");
            for (Map<String, Object> row : errors) {
                md.append("| ").append(valueOr(row.get("sampler"), "—"))
                        .append(" | ").append(valueOr(row.get("errorType"), "—"))
                        .append(" | ").append(valueOr(row.get("count"), "—"))
                        .append(" | ").append(valueOr(row.get("firstTime"), "—")).append(" |\n");
            }
            md.append('\n');
        }

        if (!slow.isEmpty()) {
            md.append("### 慢请求（Top ").append(slow.size()).append("，按平均响应时间）\n");
            md.append("| 请求 | 平均(ms) | 最大(ms) | 失败数 |\n|---|---|---|---|\n");
            for (Map<String, Object> row : slow) {
                md.append("| ").append(valueOr(row.get("label"), "—"))
                        .append(" | ").append(valueOr(row.get("avgRt"), "—"))
                        .append(" | ").append(valueOr(row.get("maxRt"), "—"))
                        .append(" | ").append(valueOr(row.get("failures"), "—")).append(" |\n");
            }
            md.append('\n');
        }

        md.append("### 实际结果\n");
        if (report == null) {
            md.append("- 尚未回传报告\n");
        } else {
            md.append("- 样本 ").append(valueOr(report.get("total"), "—"))
                    .append("，失败 ").append(valueOr(report.get("fail"), "—"))
                    .append("（错误率 ").append(percent(report.get("errorRate"))).append("）\n");
            md.append("- 平均响应 ").append(valueOr(report.get("avgRt"), "—"))
                    .append("ms，P95 ").append(valueOr(report.get("p95Rt"), "—"))
                    .append("ms，平均 TPS ").append(valueOr(report.get("avgTps"), "—")).append("\n");
        }
        md.append("\n### 期望结果\n（请补充：期望的成功率 / 响应时间 / TPS 阈值）\n\n");
        md.append("---\n*由执行记录 #").append(executionId).append(" 于 ").append(ctx.now()).append(" 自动生成*\n");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("steps", md.toString());
        result.put("errorCount", errors.size());
        return ctx.ok(result);
    }

    /** 场景名：报告里冗余了场景名，没有就回查场景表。 */
    private static String scenarioName(ScriptContext ctx, Map<String, Object> execution, Map<String, Object> report) {
        if (report != null && report.get("scenarioName") != null) {
            return String.valueOf(report.get("scenarioName"));
        }
        Map<String, Object> scenario = ctx.db.one(
                ctx.sql("spec-performance.scenario.name"), Arrays.asList(execution.get("scenarioId")));
        return scenario == null ? "（未知场景）" : String.valueOf(scenario.get("name"));
    }

    private static String valueOr(Object value, String fallback) {
        return value == null || value.toString().isEmpty() ? fallback : value.toString();
    }

    /** 错误率（0~1 小数或 0~100 百分数）→ 展示文本。 */
    private static String percent(Object value) {
        if (!(value instanceof Number number)) {
            return "—";
        }
        double ratio = number.doubleValue();
        double asPercent = ratio <= 1 ? ratio * 100 : ratio;
        return String.format(java.util.Locale.ROOT, "%.2f%%", asPercent);
    }
}
