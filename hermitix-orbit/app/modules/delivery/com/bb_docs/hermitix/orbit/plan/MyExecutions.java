package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;

/**
 * 正在执行的计划（`GET /api/v1/me/executions`，需 `plan:view`）——**跨工作空间**。
 *
 * <p>取状态为 RUNNING 的执行记录；可见性判定与内核一致：项目公开，或我是成员（ADMIN 全量）。</p>
 */
public class MyExecutions implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        if (ctx.user == null) {
            return ctx.error(1002, "未认证");
        }
        long userId = ((Number) ctx.user.get("userId")).longValue();
        Object roles = ctx.user.get("roles");
        boolean admin = roles instanceof List && ((List<?>) roles).contains("ADMIN");

        List<Object> params = new ArrayList<>();
        String access = ctx.sql("plan.executions.access");
        if (admin) {
            access = "";
        } else {
            params.add(userId);
        }

        return ctx.ok(ctx.db.list(
                ctx.sql("plan.executions.list") + access
                        + ctx.sql("plan.executions.order"),
                params));
    }
}
