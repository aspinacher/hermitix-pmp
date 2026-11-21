package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 规则新建 / 编辑（`POST/PUT /api/v1/policies/{profileId}/rules`）。 */
public class PolicyRuleUpsert implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // {profileId} 变量名与 pathId() 默认的 "id" 不符——显式取（同 PolicyRuleList，S-25 次生缺陷）。
        long profileId = ctx.pathId("profileId");
        long ruleId = pathIdOrMinusOne(ctx, "ruleId");
        Map<String, Object> body = ctx.request.body();
        String code = body.get("code") == null ? null : body.get("code").toString();
        if (code == null || code.trim().isEmpty()) {
            return ctx.error(1001, "规则码不能为空");
        }
        String type = body.get("type") == null ? null : body.get("type").toString();
        if (type == null || !isValidType(type)) {
            return ctx.error(1001, "type 必须是 MANDATORY / GATE / TRANSITION / REVIEW");
        }
        String target = body.get("target") == null ? null : body.get("target").toString();
        if (target == null || target.trim().isEmpty()) {
            return ctx.error(1001, "target 不能为空");
        }
        String predicate = body.get("predicate") == null ? null : body.get("predicate").toString();
        if (predicate == null || predicate.trim().isEmpty()) {
            return ctx.error(1001, "predicate 不能为空");
        }
        String params = body.get("params") == null ? null : body.get("params").toString();
        String strictness = body.get("strictness") == null ? null : body.get("strictness").toString();
        if (strictness == null || !"WARN".equalsIgnoreCase(strictness) && !"BLOCK".equalsIgnoreCase(strictness)) {
            return ctx.error(1001, "strictness 必须是 WARN 或 BLOCK");
        }
        String message = body.get("message") == null ? null : body.get("message").toString();
        String docUrl = body.get("doc_url") == null ? null : body.get("doc_url").toString();
        Integer enabled = intOf(body.get("enabled"));
        String now = ctx.now();

        if (ruleId <= 0) {
            long newId = ctx.db.insert(
                    ctx.sql("policy.rule.insert"),
                    new ArrayList<>(java.util.Arrays.asList(profileId, code.trim(), type, target.trim(),
                            predicate.trim(), params, strictness.toUpperCase(),
                            message, docUrl, enabled, now, now)));
            return ctx.ok(Map.of("id", newId));
        }

        ctx.db.execute(ctx.sql("policy.rule.update"),
                new ArrayList<>(java.util.Arrays.asList(profileId, code.trim(), type, target.trim(),
                        predicate.trim(), params, strictness.toUpperCase(), message, docUrl,
                        enabled, now, ruleId)));
        return ctx.ok(Map.of("id", ruleId));
    }

    private static long pathIdOrMinusOne(ScriptContext ctx, String name) {
        String raw = ctx.request.pathVar(name);
        if (raw == null) {
            return -1L;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    private static boolean isValidType(String type) {
        return "MANDATORY".equalsIgnoreCase(type) || "GATE".equalsIgnoreCase(type)
                || "TRANSITION".equalsIgnoreCase(type) || "REVIEW".equalsIgnoreCase(type);
    }

    private static int intOf(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 1;
    }
}
