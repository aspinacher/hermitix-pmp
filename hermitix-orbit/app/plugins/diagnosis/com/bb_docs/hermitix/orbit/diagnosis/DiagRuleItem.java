package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** 规则编辑 / 删除（`PUT` / `DELETE /api/v1/diag-rules/{id}`，`diag:manage`）。 */
public class DiagRuleItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("diagnosis.ruleItem.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "规则不存在");
        }
        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("diagnosis.ruleItem.delete"), Arrays.asList(id));
            return ctx.ok(Map.of("deleted", 1));
        }
        Map<String, Object> body = ctx.request.body();
        String name = DiagSupport.text(body.get("name"));
        String keywords = DiagSupport.text(body.get("keywords"));
        if (name == null || keywords == null) {
            return ctx.error(1001, "请给出规则名称与关键词");
        }
        String scope = body.get("scope") == null ? null : body.get("scope").toString().trim().toUpperCase(Locale.ROOT);
        ctx.db.execute(ctx.sql("diagnosis.ruleItem.update"),
                Arrays.asList(scope == null ? "ALL" : scope, name, keywords, DiagSupport.text(body.get("advice")),
                        Boolean.parseBoolean(String.valueOf(body.getOrDefault("enabled", true))) ? 1 : 0, id));
        return ctx.ok(Map.of("id", id));
    }
}
