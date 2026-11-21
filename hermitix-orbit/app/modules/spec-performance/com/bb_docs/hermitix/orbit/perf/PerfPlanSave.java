package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 更新**场景编排**（`PUT .../perf-plans/{id}`，需 `scenario:manage`）——引用场景整体替换。 */
public class PerfPlanSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.plan.idExists"),
                Arrays.asList(planId, projectId, workType)) == null) {
            return ctx.error(1004, "编排不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "编排名称不能为空");
        }
        // S-255：未知载荷键显式拒绝（过期键如 groups/steps 不再被静默忽略）
        String unknown = PerfSupport.unknownKeyError(body, "name", "description", "purpose",
                "triggerType", "cronExpression", "scheduledAt", "scenes");
        if (unknown != null) {
            return ctx.error(1001, unknown);
        }
        Map<String, Object> trigger = PerfPlanTrigger.normalize(body);
        if (trigger.get("error") != null) {
            return ctx.error(1001, (String) trigger.get("error"));
        }
        List<?> scenes = body.get("scenes") instanceof List ? (List<?>) body.get("scenes") : List.of();

        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("spec-performance.plan.update"),
                    Arrays.asList(name, body.get("description"), PerfSupport.text(body.get("purpose"), null),
                            trigger.get("triggerType"),
                            trigger.get("cronExpression"), trigger.get("scheduledAt"), ctx.now(), planId));
            PerfOrchScenes.replace(ctx, planId, scenes);
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", planId);
        result.put("scenes", scenes.size());
        return ctx.ok(result);
    }
}
