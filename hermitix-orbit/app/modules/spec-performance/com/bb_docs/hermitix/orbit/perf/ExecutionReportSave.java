package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 回传压测结果（`POST .../executions/{id}/report`，需 `executor:manage`——**执行机专属**回传口，
 * 与领取 / 进度同权限；前端只读，不调本口）。
 *
 * <p>由**执行节点**（executor）在压测跑完后调用：把概览指标、逐取样器统计与错误记录推给平台，
 * 平台聚合后落 `perf_report` / `perf_report_sampler` / `perf_report_error`，并把执行记录置为完成。
 * **幂等**：同一执行重复回传即整体覆盖（便于重跑或补报）。</p>
 *
 * <p>请求体：</p>
 * <pre>
 * {
 *   "status": "SUCCESS",                     // 可选，默认 DONE
 *   "startTime": "2026-10-06 10:00:00",      // 可选
 *   "endTime":   "2026-10-06 10:05:00",      // 可选，默认取当前时间
 *   "durationMs": 300000,                    // 可选
 *   "metrics": {                             // 概览指标（也可直接放在顶层）
 *     "totalSamples": 12000, "successSamples": 11940, "failSamples": 60,
 *     "errorRate": 0.005, "avgRt": 42.5, "minRt": 8, "maxRt": 1200,
 *     "medianRt": 38, "p90Rt": 70, "p95Rt": 95, "p99Rt": 220,
 *     "avgTps": 400.2, "maxTps": 520, "sentKb": 1024.5, "receivedKb": 20480.0
 *   },
 *   "samplers": [ { "label": "登录", "samples": 6000, "failures": 30, "avgRt": 40, "p95Rt": 90, "avgTps": 200 } ],
 *   "errors":   [ { "sampler": "登录", "errorType": "AssertionFailure", "message": "响应码非 200", "count": 30 } ],
 *   "logs":     [ { "t": 12340, "sampler": "登录", "level": "ERROR", "message": "响应码非 200" } ]  // 逐条失败样本，封顶 1000（S-193）
 * }
 * </pre>
 */
public class ExecutionReportSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.idScenario"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        Map<String, Object> body = ctx.request.body();
        Map<String, Object> metrics = metricsOf(body);
        long scenarioId = ((Number) execution.get("scenarioId")).longValue();
        String scenarioName = nameOf(ctx, scenarioId);

        String now = ctx.now();
        String status = text(body.get("status"), "DONE");
        String startTime = text(body.get("startTime"), null);
        String endTime = text(body.get("endTime"), now);
        Long durationMs = PerfSupport.asLong(body.get("durationMs"));

        Long total = PerfSupport.asLong(metrics.get("totalSamples"));
        Long success = PerfSupport.asLong(metrics.get("successSamples"));
        Long fail = PerfSupport.asLong(metrics.get("failSamples"));
        Double errorRate = PerfSupport.asDouble(metrics.get("errorRate"));
        if (errorRate == null && total != null && total > 0 && fail != null) {
            errorRate = (double) fail / total;
        }

        List<Object> params = new ArrayList<>(Arrays.asList(
                projectId, workType, executionId, scenarioId, scenarioName, status, startTime, endTime, durationMs,
                total, success, fail, errorRate,
                PerfSupport.asDouble(metrics.get("avgRt")), PerfSupport.asDouble(metrics.get("minRt")),
                PerfSupport.asDouble(metrics.get("maxRt")), PerfSupport.asDouble(metrics.get("medianRt")),
                PerfSupport.asDouble(metrics.get("p90Rt")), PerfSupport.asDouble(metrics.get("p95Rt")),
                PerfSupport.asDouble(metrics.get("p99Rt")),
                PerfSupport.asDouble(metrics.get("avgTps")), PerfSupport.asDouble(metrics.get("maxTps")),
                PerfSupport.asDouble(metrics.get("sentKb")), PerfSupport.asDouble(metrics.get("receivedKb"))));

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("spec-performance.report.idByExecution"), Arrays.asList(executionId));
        long reportId;
        if (existing == null) {
            List<Object> insertParams = new ArrayList<>(params);
            insertParams.add(now);
            insertParams.add(now);
            reportId = ctx.db.insert(
                    ctx.sql("spec-performance.report.insert"),
                    insertParams);
        } else {
            reportId = ((Number) existing.get("id")).longValue();
            List<Object> updateParams = new ArrayList<>(params);
            updateParams.add(now);
            updateParams.add(reportId);
            ctx.db.execute(
                    ctx.sql("spec-performance.report.update"),
                    updateParams);
        }

        // 逐取样器与错误记录：整体覆盖（先删后写），保证重复回传不叠加
        ctx.db.execute(ctx.sql("spec-performance.reportSampler.deleteByReport"), Arrays.asList(reportId));
        ctx.db.execute(ctx.sql("spec-performance.reportError.deleteByReport"), Arrays.asList(reportId));
        for (Map<String, Object> sampler : rows(body.get("samplers"))) {
            ctx.db.execute(
                    ctx.sql("spec-performance.reportSampler.insert"),
                    Arrays.asList(reportId, text(sampler.get("label"), "-"),
                            PerfSupport.asLong(sampler.get("samples")), PerfSupport.asLong(sampler.get("failures")),
                            PerfSupport.asDouble(sampler.get("errorRate")),
                            PerfSupport.asDouble(sampler.get("avgRt")), PerfSupport.asDouble(sampler.get("minRt")),
                            PerfSupport.asDouble(sampler.get("maxRt")), PerfSupport.asDouble(sampler.get("medianRt")),
                            PerfSupport.asDouble(sampler.get("p90Rt")), PerfSupport.asDouble(sampler.get("p95Rt")),
                            PerfSupport.asDouble(sampler.get("p99Rt")), PerfSupport.asDouble(sampler.get("avgTps"))));
        }
        String errorTime = endTime;
        for (Map<String, Object> error : rows(body.get("errors"))) {
            ctx.db.execute(
                    ctx.sql("spec-performance.reportError.insert"),
                    Arrays.asList(reportId, text(error.get("sampler"), null),
                            text(error.get("errorType"), null), text(error.get("message"), null),
                            PerfSupport.asLong(error.get("count")),
                            text(error.get("firstTime"), errorTime), text(error.get("lastTime"), errorTime)));
        }

        // 时间序列（趋势图）：整体覆盖，逐点落一行
        ctx.db.execute(ctx.sql("spec-performance.reportSeries.deleteByReport"), Arrays.asList(reportId));
        Long bucketMs = PerfSupport.asLong(body.get("bucketMs"));
        for (Map<String, Object> point : rows(body.get("series"))) {
            ctx.db.execute(ctx.sql("spec-performance.reportSeries.insert"),
                    Arrays.asList(reportId, PerfSupport.asLong(point.get("t")),
                            PerfSupport.asDouble(point.get("tps")), PerfSupport.asDouble(point.get("rt")),
                            PerfSupport.asLong(point.get("users")), PerfSupport.asLong(point.get("errors")),
                            bucketMs));
        }

        // 报错日志（逐条失败样本；S-193）：整体覆盖，**封顶 1000 行**——别把一次大压测的
        // 几十万条失败全灌进来（聚合明细看错误记录，这里给的是可排查的个别行）
        ctx.db.execute(ctx.sql("spec-performance.reportLog.deleteByReport"), Arrays.asList(reportId));
        int logCap = 1000;
        for (Map<String, Object> log : rows(body.get("logs"))) {
            if (logCap-- <= 0) {
                break;
            }
            ctx.db.execute(ctx.sql("spec-performance.reportLog.insert"),
                    Arrays.asList(reportId, PerfSupport.asLong(log.get("t")),
                            text(log.get("sampler"), null), text(log.get("level"), "ERROR"),
                            text(log.get("message"), null)));
        }

        // 执行记录随之置为完成（结束时间与耗时；状态以本报告为准）
        ctx.db.execute(ctx.sql("spec-performance.execution.finish"),
                Arrays.asList(status, endTime, durationMs == null ? null : durationMs / 1000, executionId));
        // 释放执行机的并发位：领取时 +1，终结（成功/失败/停止）必须 -1——否则节点永远「并发已满」，
        // 池子里少一台可用的执行机（真机冒烟抓到过）。
        releaseNodeSlot(ctx, executionId);
        // planRun 收敛（S-309 W4）：本次执行属于某次编排 run 时，检查该 run 是否全部终结——
        // 无 PENDING 剩余则把 run 置为最终态（有 FAILED 即 FAILED，否则 SUCCESS）。
        convergePlanRun(ctx, executionId);

        ctx.publish(PerfSupport.EVENT_EXECUTION_CHANGED, PerfSupport.payload(
                "executionId", executionId, "scenarioId", scenarioId, "scenarioName", scenarioName,
                "projectId", projectId, "workType", workType, "status", status,
                // 执行人＝**发起这次执行的人**（`perf_execution.operator` 快照），不是回传调用方（那是执行机）
                "operator", execution.get("operatorName"),
                "reportId", reportId, "totalSamples", total, "errorRate", errorRate,
                "avgRt", PerfSupport.asDouble(metrics.get("avgRt")),
                "avgTps", PerfSupport.asDouble(metrics.get("avgTps")), "durationMs", durationMs));

        return ctx.ok(Map.of("reportId", reportId, "executionId", executionId));
    }

    /** 概览指标：优先取 `metrics` 对象，缺省时退回请求体顶层。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> metricsOf(Map<String, Object> body) {
        Object metrics = body.get("metrics");
        return metrics instanceof Map ? (Map<String, Object>) metrics : body;
    }

    /** 释放该执行占用的执行机并发位，并**删除持有行**——回传即完成交割：
     *  持有表只表达「执行机正在/将要处理这条执行」，报告落库后它不再持有。
     *  若只减计数不删行，心跳的 holdings 会永远带着这条（STOPPED 也在 holdings 里，
     *  无法区分「待发现的停止指令」与「已交割的历史」）。 */
    static void releaseNodeSlot(ScriptContext ctx, long executionId) {
        Map<String, Object> holding = ctx.db.one(
                ctx.sql("spec-performance.executionNode.getNode"),
                List.of(executionId));
        if (holding == null) {
            return;
        }
        Object nodeId = holding.get("nodeId");
        if (nodeId instanceof Number number) {
            // S-309 R2：占用位活在 Machine.status JSON——读改写 −1（report 即交割）
            PerfSupport.shiftMachineRunning(ctx, number.longValue(), -1);
        }
        ctx.db.execute(ctx.sql("spec-performance.executionNode.delete"), List.of(executionId));
    }

    /**
     * planRun 收敛（S-309 W4）：本次执行属于某次编排 run（plan_run_id 非空）时，
     * 检查该 run 下是否还有 PENDING 执行——没有即全部终结，把 run 置为最终态：
     * 任一执行 FAILED ⇒ run FAILED，否则 SUCCESS。幂等（只从 PENDING 收敛，已收敛不动）。
     */
    static void convergePlanRun(ScriptContext ctx, long executionId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.execution.planRunId"), List.of(executionId));
        if (row == null || row.get("planRunId") == null) {
            return; // 直接执行的执行（非编排发起）没有 run，跳过
        }
        long runId = ((Number) row.get("planRunId")).longValue();
        Map<String, Object> pending = ctx.db.one(
                ctx.sql("spec-performance.planRun.pendingCount"), List.of(runId));
        long pendingCount = pending == null || pending.get("c") == null
                ? 0L : ((Number) pending.get("c")).longValue();
        if (pendingCount > 0) {
            return; // 还有未终结的执行，run 维持 PENDING
        }
        Map<String, Object> failed = ctx.db.one(
                ctx.sql("spec-performance.planRun.failureCount"), List.of(runId));
        long failedCount = failed == null || failed.get("c") == null
                ? 0L : ((Number) failed.get("c")).longValue();
        String finalStatus = failedCount > 0 ? "FAILED" : "SUCCESS";
        ctx.db.execute(ctx.sql("spec-performance.planRun.converge"),
                List.of(finalStatus, runId));
    }

    /** 请求体里的数组字段 → 对象列表（非数组/缺失即空）。 */
    /** 请求体里的数组字段 → 对象列表（非数组/缺失即空）。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object value) {
        if (!(value instanceof List)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : (List<Object>) value) {
            if (item instanceof Map) {
                result.add((Map<String, Object>) item);
            }
        }
        return result;
    }

    private static String text(Object value, String fallback) {
        return value == null || value.toString().isEmpty() ? fallback : value.toString();
    }

    /** 场景名（冗余进报告，列表与详情不必再连场景表）；取不到返回 null。 */
    private static String nameOf(ScriptContext ctx, long scenarioId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.scenario.name"), Arrays.asList(scenarioId));
        return row == null ? null : (String) row.get("name");
    }
}
