package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除**场景编排**（`DELETE .../perf-plans/{id}`，需 `scenario:manage`）——连同引用与运行记录。
 *
 * <p>**不动场景本身**（S-160）：场景是独立资产，删编排只解除引用。</p>
 */
public class PerfPlanDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.plan.idExists"),
                Arrays.asList(planId, projectId, workType)) == null) {
            return ctx.error(1004, "编排不存在");
        }
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("spec-performance.orchScene.deleteByPlan"), Arrays.asList(planId));
            ctx.db.execute(ctx.sql("spec-performance.planRun.delete"), Arrays.asList(planId));
            ctx.db.execute(ctx.sql("spec-performance.plan.delete"), Arrays.asList(planId));
            return null;
        });
        return ctx.ok(Map.of("deleted", true));
    }
}
