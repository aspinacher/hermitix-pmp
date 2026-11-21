package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 场景「压力配置」列表（`GET .../scenarios/{id}/group-pressures`，需 `scenario:view`）。
 * 每个**已勾选**线程组一条，字段为最终生效值。
 */
public class GroupPressureList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.groupPressure.listWithExt"),
                Arrays.asList(scenarioId, projectId, workType)));
    }
}
