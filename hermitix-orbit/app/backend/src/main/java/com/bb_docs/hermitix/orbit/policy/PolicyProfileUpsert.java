package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 规范档新建 / 编辑（`POST/PUT /api/v1/policies`）。平台级项目可选，项目级必填 project_id + 可选 work_type。 */
public class PolicyProfileUpsert implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = pathIdOrMinusOne(ctx);
        Map<String, Object> body = ctx.request.body();
        String scope = body.get("scope") == null ? null : body.get("scope").toString();
        if (scope == null || (!"GLOBAL".equals(scope) && !"PROJECT".equals(scope))) {
            return ctx.error(1001, "scope 必须是 GLOBAL 或 PROJECT");
        }
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "规范档名称不能为空");
        }
        Long projectId = longOf(body.get("project_id"));
        String workType = body.get("work_type") == null ? null : body.get("work_type").toString();
        if ("PROJECT".equals(scope) && projectId == null) {
            return ctx.error(1001, "项目级规范档必须指定 project_id");
        }
        Integer enabled = intOf(body.get("enabled"));
        String now = ctx.now();

        if (id <= 0) {
            long newId = ctx.db.insert(
                    ctx.sql("policy.profile.insert"),
                    new ArrayList<>(java.util.Arrays.asList(scope, projectId, workType, name.trim(),
                            enabled, now, now)));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", newId);
            result.put("scope", scope);
            result.put("name", name.trim());
            return ctx.ok(result);
        }

        ctx.db.execute(ctx.sql("policy.profile.update"),
                new ArrayList<>(java.util.Arrays.asList(scope, projectId, workType, name.trim(),
                        enabled, now, id)));
        return ctx.ok(Map.of("id", id));
    }

    private static long pathIdOrMinusOne(ScriptContext ctx) {
        String raw = ctx.request.pathVar("id");
        if (raw == null) {
            return -1L;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    private static Long longOf(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    private static int intOf(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 1;
    }
}
