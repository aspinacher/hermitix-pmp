package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 外部事件触发计划执行（`POST /api/v1/hooks/plans/{token}`，**匿名**——清单标了 `anonymous`）。
 *
 * <p>代码提交 / MR 合并 / CI 把事件 POST 到这里：按 token 找到已启用的计划，**登记一次执行**
 * （`plan_execution.trigger_type = HOOK`）。token 即凭据（见 {@link PlanHook}）；
 * 计划的 `branchFilter` 非空时，只在该事件的分支 / ref **包含**它时才触发（不匹配则返回 `triggered=false`，
 * 不算错误——很多 webhook 会推所有分支）。</p>
 *
 * <p>请求体按各路 webhook 的常见字段尽力识别分支：`ref` / `branch` / `refName`；也支持 URL 上 `?ref=`。</p>
 */
public class PlanHookTrigger implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        Map<String, Object> hook = ctx.db.one(
                ctx.sql("plan.hook.byToken"),
                Arrays.asList(token));
        if (hook == null || !PlanSupport.truthy(hook.get("enabled"))) {
            return ctx.error(1004, "触发令牌无效或已停用");
        }

        String branchFilter = text(hook.get("branchFilter"));
        if (branchFilter != null) {
            String ref = ref(ctx);
            if (ref == null || !ref.contains(branchFilter)) {
                Map<String, Object> skipped = new LinkedHashMap<>();
                skipped.put("triggered", false);
                skipped.put("reason", "分支不匹配（要求包含 " + branchFilter + "）");
                return ctx.ok(skipped);
            }
        }

        String now = ctx.now();
        long executionId = ctx.db.insert(
                ctx.sql("plan.execution.insertHook"),
                Arrays.asList(hook.get("projectId"), hook.get("workType"), hook.get("planId"),
                        now, "webhook", now));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("triggered", true);
        result.put("executionId", executionId);
        result.put("planId", hook.get("planId"));
        return ctx.ok(result);
    }

    /** 从 webhook 载荷 / 查询串里取分支或 ref（取不到返回 null）。 */
    private static String ref(ScriptContext ctx) {
        String fromQuery = ctx.request.param("ref");
        if (fromQuery != null && !fromQuery.isEmpty()) {
            return fromQuery;
        }
        Map<String, Object> body;
        try {
            body = ctx.request.body();
        } catch (Exception ignored) {
            return null;
        }
        if (body == null) {
            return null;
        }
        for (String key : new String[] {"ref", "branch", "refName"}) {
            if (body.get(key) != null && !body.get(key).toString().isEmpty()) {
                return body.get(key).toString();
            }
        }
        return null;
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }
}
