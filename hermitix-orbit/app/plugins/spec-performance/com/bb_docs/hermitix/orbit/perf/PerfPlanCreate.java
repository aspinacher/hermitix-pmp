package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新建**场景编排**（`POST .../perf-plans`，需 `scenario:manage`）。
 *
 * <p>入参 `{name, description, purpose, triggerType, cronExpression, scheduledAt, scenes[]}`；
 * 初始 DRAFT。**允许先建空的**（`scenes` 可省）——场景在「场景设计」页定义好后再挑进来。</p>
 */
public class PerfPlanCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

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

        String now = ctx.now();
        long[] planId = {0};
        ctx.db.tx(() -> {
            planId[0] = ctx.db.insert(
                    ctx.sql("spec-performance.plan.insert"),
                    Arrays.asList(projectId, workType, name, body.get("description"),
                            PerfSupport.text(body.get("purpose"), null),
                            trigger.get("triggerType"),
                            trigger.get("cronExpression"), trigger.get("scheduledAt"),
                            ctx.user == null ? null : ctx.user.get("username"), now, now));
            PerfOrchScenes.replace(ctx, planId[0], scenes);
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", planId[0]);
        result.put("scenes", scenes.size());
        return ctx.ok(result);
    }
}
