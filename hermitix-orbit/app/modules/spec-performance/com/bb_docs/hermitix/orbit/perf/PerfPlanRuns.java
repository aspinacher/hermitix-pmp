package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 压测计划的运行记录（`GET .../perf-plans/{id}/runs`，需 `scenario:view`）。 */
public class PerfPlanRuns implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.planRun.list"),
                Arrays.asList(planId, projectId, workType)));
    }
}
