package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 执行记录详情「**场景设置**」（`GET .../executions/{id}/settings`，需 `scenario:view`）——S-192。
 *
 * <p>返回这次执行**当时的设置快照**：引擎 / 运行时 / 延时 / 并发 + 压力组明细 + 串并行与出错处理。
 * 取自 `perf_execution`（起始时快照的 engine/runtime/delay_sec/users/duration_sec）与
 * `perf_execution_group` / `perf_execution_option`（起始时落快照）——**不是**场景当前值，
 * 所以「跑了之后又改了场景，再回看这条记录」看到的仍是那一次跑的设置。</p>
 */
public class ExecutionSettings implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getSettings"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("execution", execution);
        result.put("groups", ctx.db.list(
                ctx.sql("spec-performance.executionGroup.list"), Arrays.asList(executionId)));
        Map<String, Object> option = ctx.db.one(
                ctx.sql("spec-performance.executionOption.get"), Arrays.asList(executionId));
        result.put("parallel", option != null && Integer.valueOf(1).equals(option.get("parallel")));
        result.put("onError", option == null ? "CONTINUE" : option.get("onError"));
        return ctx.ok(result);
    }
}
