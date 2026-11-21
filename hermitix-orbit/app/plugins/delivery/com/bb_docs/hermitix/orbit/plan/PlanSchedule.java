package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 设置计划排期（`PUT .../plans/{id}/schedule`，需 `plan:manage`）：甘特图 / WBS 的**计划 vs 实际**排期与人工。
 *
 * <p>入参：`plannedStart` / `plannedEnd`（计划起止）、`actualStart` / `actualEnd`（实际起止）、`effort`（人工，人天）。
 * 分别写**扩展表** `plan_schedule`（计划）与 `plan_actual`（实际 + 人工）——都不改 `test_plan` 主表。</p>
 */
public class PlanSchedule implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> plan = ctx.db.one(
                ctx.sql("plan.exists"),
                Arrays.asList(id, projectId, workType));
        if (plan == null) {
            return ctx.error(1004, "计划不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String plannedStart = text(body.get("plannedStart"));
        String plannedEnd = text(body.get("plannedEnd"));
        String actualStart = text(body.get("actualStart"));
        String actualEnd = text(body.get("actualEnd"));
        Double effort = body.get("effort") instanceof Number ? ((Number) body.get("effort")).doubleValue() : null;

        // 计划起止（plan_schedule）
        int planned = ctx.db.execute(
                ctx.sql("plan.schedule.update"),
                Arrays.asList(plannedStart, plannedEnd, id));
        if (planned == 0) {
            ctx.db.insert(ctx.sql("plan.schedule.insert"),
                    Arrays.asList(id, plannedStart, plannedEnd));
        }

        // 实际起止 + 人工（plan_actual）
        int actual = ctx.db.execute(
                ctx.sql("plan.actual.update"),
                Arrays.asList(actualStart, actualEnd, effort, id));
        if (actual == 0) {
            ctx.db.insert(
                    ctx.sql("plan.actual.insert"),
                    Arrays.asList(id, actualStart, actualEnd, effort));
        }
        return ctx.ok(Map.of("updated", true));
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }
}
