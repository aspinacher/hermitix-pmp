package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 场景的线程组（`GET .../scenarios/{id}/thread-groups`，需 `scenario:view`）。 */
public class ThreadGroupList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.threadGroup.listScoped"),
                Arrays.asList(scenarioId, projectId, workType)));
    }
}
