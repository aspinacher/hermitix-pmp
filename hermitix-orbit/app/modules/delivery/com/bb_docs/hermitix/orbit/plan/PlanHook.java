package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 计划的**外部触发令牌**（H-11）：`GET/PUT .../plans/{id}/hook`。
 *
 * <p>开启后该计划得到一个 **hook token**；外部（代码提交 / MR 合并 / CI）POST 到
 * `/api/v1/hooks/plans/{token}`（匿名，见 {@link PlanHookTrigger}）即触发执行。PUT 传 `{enabled, branchFilter,
 * rotateToken}`：`rotateToken` 换新令牌（旧链接即刻失效），`branchFilter` 非空时只在 ref/分支名包含它时触发。</p>
 *
 * <p>token 即凭据（与文档分享链接同思路）——故读 token 要 `plan:manage`（`plan:view` 看不到），
 * 避免只读用户拿到触发权。</p>
 */
public class PlanHook implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();
        if (ctx.db.one(ctx.sql("plan.exists"),
                Arrays.asList(planId, projectId, workType)) == null) {
            return ctx.error(1004, "计划不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            return ctx.ok(view(ctx, planId));
        }
        return ctx.ok(save(ctx, planId));
    }

    private Map<String, Object> view(ScriptContext ctx, long planId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("plan.hook.select"), Arrays.asList(planId));
        Map<String, Object> result = new LinkedHashMap<>();
        boolean enabled = row != null && PlanSupport.truthy(row.get("enabled"));
        result.put("enabled", enabled);
        // 令牌只在**启用**时回显（停用即视为失效）
        result.put("token", enabled && row != null ? row.get("token") : null);
        result.put("branchFilter", row == null ? null : row.get("branchFilter"));
        return result;
    }

    private Map<String, Object> save(ScriptContext ctx, long planId) {
        Map<String, Object> body = ctx.request.body();
        boolean enabled = PlanSupport.truthy(body.get("enabled"));
        String branchFilter = text(body.get("branchFilter"));
        boolean rotate = PlanSupport.truthy(body.get("rotateToken"));
        String now = ctx.now();
        Map<String, Object> existing = ctx.db.one(
                ctx.sql("plan.hook.selectToken"), Arrays.asList(planId));
        String token = existing == null ? null : String.valueOf(existing.get("token"));
        if (token == null || rotate) {
            token = UUID.randomUUID().toString().replace("-", "");
        }
        if (existing == null) {
            ctx.db.insert(ctx.sql("plan.hook.insert"),
                    Arrays.asList(planId, token, enabled ? 1 : 0, branchFilter, now));
        } else {
            ctx.db.execute(ctx.sql("plan.hook.update"),
                    Arrays.asList(token, enabled ? 1 : 0, branchFilter, now, planId));
        }
        return view(ctx, planId);
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }
}
