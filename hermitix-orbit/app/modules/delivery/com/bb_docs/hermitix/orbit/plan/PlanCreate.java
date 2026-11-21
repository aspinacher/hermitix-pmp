package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 新建计划（`POST .../plans`，需 `plan:manage`）；初始 DRAFT，scheduleType 由 cron 是否为空推导。 */
public class PlanCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "计划名称不能为空");
        }

        String cron = body.get("cronExpression") == null ? null : body.get("cronExpression").toString();
        boolean hasCron = cron != null && !cron.trim().isEmpty();
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(name.trim());
        params.add(body.get("description"));
        params.add(body.get("environment"));
        params.add(PlanSupport.joinCaseIds(body.get("caseIds")));
        params.add(hasCron ? "CRON" : "MANUAL");
        params.add(cron);
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);

        long id = ctx.db.insert(ctx.sql("plan.insert"), params);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "DRAFT");
        return ctx.ok(result);
    }
}
