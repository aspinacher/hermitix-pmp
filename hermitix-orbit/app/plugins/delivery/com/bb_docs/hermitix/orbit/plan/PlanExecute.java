package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 触发计划执行（`POST .../plans/{id}/execute`，需 `plan:manage`）。
 *
 * <p>入参 `{triggerType}`（缺省 MANUAL）。当前只登记一条执行记录；真正的调度与用例编排留待后续。</p>
 */
public class PlanExecute implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("plan.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "计划不存在");
        }

        Map<String, Object> body = ctx.request.body();
        Object trigger = body.get("triggerType");
        String triggerType = trigger == null || trigger.toString().isEmpty() ? "MANUAL" : trigger.toString();
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(id);
        params.add(triggerType);
        params.add(now);
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        long execId = ctx.db.insert(
                ctx.sql("plan.execution.insert"),
                params);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("executionId", execId);
        result.put("status", "RUNNING");
        return ctx.ok(result);
    }
}
