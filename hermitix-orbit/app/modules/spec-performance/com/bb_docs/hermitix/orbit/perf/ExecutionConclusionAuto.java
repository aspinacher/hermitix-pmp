package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **按阈值自动给执行下结论**（`POST .../executions/conclusion/auto`，需 `scenario:manage`）。
 *
 * <p>结论平时是**人**的判断（见 {@link ExecutionConclusionSave}）；这里是「一键按规则生成」：读该次执行的
 * 报告错误率（`perf_report.error_rate`），**≤ 阈值判 PASS，> 阈值判 FAIL**，没报告或零样本判 PENDING。
 * 阈值走基础配置 {@code perf.conclusion.max-error-rate}（默认 1%）。批量，只处理本工作空间的执行。</p>
 */
public class ExecutionConclusionAuto implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        double threshold = PerfSupport.configDouble(ctx, PerfSupport.CONCLUSION_MAX_ERROR_RATE_KEY,
                PerfSupport.DEFAULT_MAX_ERROR_RATE);
        String operator = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        String note = String.format(Locale.ROOT, "自动生成（错误率阈值 %.2f%%）", threshold * 100);

        List<Long> ids = new ArrayList<>();
        Object raw = ctx.request.body().get("executionIds");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                Long id = PerfSupport.asLong(item);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要判定的执行记录（executionIds）");
        }

        String now = ctx.now();
        int pass = 0;
        int fail = 0;
        int pending = 0;
        int updated = 0;
        for (Long executionId : ids) {
            if (ctx.db.one(ctx.sql("spec-performance.execution.idExists"),
                    Arrays.asList(executionId, projectId, workType)) == null) {
                continue;
            }
            Map<String, Object> report = ctx.db.one(
                    ctx.sql("spec-performance.report.errorRate"),
                    Arrays.asList(executionId));
            Double samples = report == null ? null : PerfSupport.asDouble(report.get("totalSamples"));
            Double errorRate = report == null ? null : PerfSupport.asDouble(report.get("errorRate"));
            String state;
            if (samples == null || samples == 0 || errorRate == null) {
                state = "PENDING";
                pending++;
            } else if (errorRate <= threshold) {
                state = "PASS";
                pass++;
            } else {
                state = "FAIL";
                fail++;
            }

            int changed = ctx.db.execute(ctx.sql("spec-performance.conclusion.update"),
                    Arrays.asList(state, note, operator, now, executionId));
            if (changed == 0) {
                ctx.db.insert(ctx.sql("spec-performance.conclusion.insert"),
                        Arrays.asList(executionId, state, note, operator, now));
            }
            updated++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", updated);
        result.put("pass", pass);
        result.put("fail", fail);
        result.put("pending", pending);
        result.put("threshold", threshold);
        return ctx.ok(result);
    }
}
