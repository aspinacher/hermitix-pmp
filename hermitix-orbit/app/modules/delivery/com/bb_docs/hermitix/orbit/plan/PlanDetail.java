package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 计划详情（`GET .../plans/{id}`，需 `plan:view`）——含 caseIds / caseCount。 */
public class PlanDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("plan.detail.select"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "计划不存在");
        }
        PlanSupport.decorate(row);
        return ctx.ok(row);
    }
}
