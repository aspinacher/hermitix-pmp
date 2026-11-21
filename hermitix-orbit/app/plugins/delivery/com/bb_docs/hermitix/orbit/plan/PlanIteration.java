package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 把若干计划**归入某项目迭代**（`POST .../plans/iteration`，需 `plan:manage`）。
 *
 * <p>请求体 `{planIds: [1,2], iterationId: 3}`——批量；`iterationId` 为空表示**清除归属**。
 * 归属存扩展表 `plan_iteration`；迭代是内核表 `sys_project_iteration`。列表按迭代筛选见 {@link PlanList}。</p>
 */
public class PlanIteration implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        Long iterationId = asLong(body.get("iterationId"));
        if (iterationId != null && ctx.db.one(
                ctx.sql("plan.iteration.exists"),
                Arrays.asList(iterationId, projectId)) == null) {
            return ctx.error(1004, "迭代不存在");
        }

        List<Long> ids = new ArrayList<>();
        Object raw = body.get("planIds");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                Long id = asLong(item);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要设置的计划（planIds）");
        }

        String now = ctx.now();
        int updated = 0;
        for (Long planId : ids) {
            if (ctx.db.one(ctx.sql("plan.exists"),
                    Arrays.asList(planId, projectId, workType)) == null) {
                continue;
            }
            if (iterationId == null) {
                ctx.db.execute(ctx.sql("plan.iteration.deleteByPlan"), Arrays.asList(planId));
            } else {
                int changed = ctx.db.execute(
                        ctx.sql("plan.iteration.update"),
                        Arrays.asList(iterationId, now, planId));
                if (changed == 0) {
                    ctx.db.insert(ctx.sql("plan.iteration.insert"),
                            Arrays.asList(planId, iterationId, now));
                }
            }
            updated++;
        }
        return ctx.ok(Map.of("updated", updated));
    }

    private static Long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.matches("-?\\d+") ? Long.parseLong(text) : null;
    }
}
