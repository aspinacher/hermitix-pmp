package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 压测计划列表（`GET .../perf-plans`，需 `scenario:view`）。 */
public class PerfPlanList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.plan.list"),
                Arrays.asList(projectId, workType)));
    }
}
