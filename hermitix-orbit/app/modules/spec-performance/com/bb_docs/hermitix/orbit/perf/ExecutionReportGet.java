package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 压测报告详情（`GET .../executions/{id}/report`，需 `scenario:view`）。
 *
 * <p>返回 `{execution, report, samplers, errors}`：执行记录、概览指标、逐取样器统计与错误记录。
 * 尚未回传结果时 `report` 为 null（前端提示「等待执行节点回传」）。</p>
 */
public class ExecutionReportGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getReport"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("execution", execution);

        Map<String, Object> report = ctx.db.one(
                ctx.sql("spec-performance.report.get"), Arrays.asList(executionId));
        result.put("report", report);
        if (report == null) {
            result.put("samplers", List.of());
            result.put("errors", List.of());
            result.put("logs", List.of());
            return ctx.ok(result);
        }

        long reportId = ((Number) report.get("id")).longValue();
        result.put("samplers", ctx.db.list(
                ctx.sql("spec-performance.reportSampler.list"),
                Arrays.asList(reportId)));
        result.put("errors", ctx.db.list(
                ctx.sql("spec-performance.reportError.list"),
                Arrays.asList(reportId)));
        // 时间序列（趋势图用）：按 t 升序逐点返回（`bucketMs` 每行都带，前端取首行）
        result.put("series", ctx.db.list(
                ctx.sql("spec-performance.reportSeries.list"),
                Arrays.asList(reportId)));
        // 报错日志（逐条失败样本；S-193）
        result.put("logs", ctx.db.list(
                ctx.sql("spec-performance.reportLog.list"),
                Arrays.asList(reportId)));
        return ctx.ok(result);
    }
}
