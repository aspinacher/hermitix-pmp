package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

/**
 * **场景编排**详情（`GET .../perf-plans/{id}`，需 `scenario:view`）——编排头 + 按序**引用的场景**。
 *
 * <p>场景自身的内容（脚本行）不在这里展开：那是「场景设计」页的事，编排只关心「跑哪些场景、什么顺序」。</p>
 */
public class PerfPlanDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();

        Map<String, Object> plan = ctx.db.one(
                ctx.sql("spec-performance.plan.detail"),
                Arrays.asList(planId, projectId, workType));
        if (plan == null) {
            return ctx.error(1004, "编排不存在");
        }
        plan.put("scenes", new ArrayList<>(ctx.db.list(
                ctx.sql("spec-performance.orchScene.list"), Arrays.asList(planId))));
        return ctx.ok(plan);
    }
}
