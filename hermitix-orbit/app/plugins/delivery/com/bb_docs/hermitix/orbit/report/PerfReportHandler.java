package com.bb_docs.hermitix.orbit.report;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 把**压测执行完成**汇总进报告中心（订阅 `perf.execution.changed`）。
 *
 * <p>性能插件在**完成回传**（`ExecutionReportSave`）时广播的事件带 `reportId`；领取 / 进度 / 停止的事件
 * **不带**——故据此判定「该产出一份报告」。写入 `report` 表（`trigger_type=PERF`），通过率取
 * `1 - errorRate`。**幂等**：同一 `execution_id` 已有报告则跳过。发布方（性能）**不必知道**报告插件在听，
 * 这正是「未启用报告插件 → 联动自然失效」的实现。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public class PerfReportHandler implements EventHandler {

    @Override
    public void handle(ScriptContext ctx) {
        Map<String, Object> payload = ctx.payload == null ? Map.of() : ctx.payload;
        if (payload.get("reportId") == null) {
            return; // 非「完成」事件：不产出报告
        }
        Long projectId = asLong(payload.get("projectId"));
        String workType = text(payload.get("workType"));
        String executionId = text(payload.get("executionId"));
        if (projectId == null || workType == null || executionId == null) {
            return;
        }
        // 幂等：同一执行已建报告则跳过（重复回传 / 重放事件都不叠加）
        if (ctx.db.one(ctx.sql("report.ingest.byExecution"),
                Arrays.asList(executionId, projectId, workType)) != null) {
            return;
        }

        long total = asLong(payload.get("totalSamples")) == null ? 0L : asLong(payload.get("totalSamples"));
        Double errorRate = asDouble(payload.get("errorRate"));
        double rate = errorRate == null ? 0.0 : errorRate;
        long failed = Math.round(rate * total);
        long passed = Math.max(0, total - failed);
        Long durationMs = asLong(payload.get("durationMs"));
        String status = text(payload.get("status"));

        ctx.db.insert(ctx.sql("report.ingest.insert"), Arrays.asList(
                projectId, workType, null, text(payload.get("scenarioName")), executionId,
                status == null ? "DONE" : status, total, passed, failed, 0L,
                1.0 - rate, "PERF", null, ctx.now(), durationMs));
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Double asDouble(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(value.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
