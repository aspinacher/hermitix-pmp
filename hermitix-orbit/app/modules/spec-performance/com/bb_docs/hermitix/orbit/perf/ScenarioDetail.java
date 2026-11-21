package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 场景详情（`GET .../scenarios/{id}`，需 `scenario:view`）。 */
public class ScenarioDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.scenario.detail"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "记录不存在");
        }
        return ctx.ok(row);
    }
}
