package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 场景环境变量列表（`GET .../scenarios/{id}/env`，需 `scenario:view`）——压测时注入执行机。 */
public class EnvVarList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.env.list"),
                Arrays.asList(scenarioId, projectId, workType)));
    }
}
