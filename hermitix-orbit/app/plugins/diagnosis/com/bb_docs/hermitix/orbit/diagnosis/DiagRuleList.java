package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 规则库列表 / 新建（`GET` / `POST /api/v1/diag-rules`，`diag:view` / `diag:manage`）——**平台级**（不按项目分）。
 *
 * <p>首次读取（表为空）自动种入内置规则库（见 {@link DiagSupport#ensureRules}）。规则 = 名称 + 关键词
 * （逗号分隔，任一命中即触发）+ 建议 / 排查方向（Markdown）+ 作用域（ALL/DB/JVM/NETWORK/APP）。</p>
 */
public class DiagRuleList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String name = DiagSupport.text(body.get("name"));
            String keywords = DiagSupport.text(body.get("keywords"));
            if (name == null || keywords == null) {
                return ctx.error(1001, "请给出规则名称与关键词");
            }
            String scope = body.get("scope") == null ? null : body.get("scope").toString().trim().toUpperCase(Locale.ROOT);
            Map<String, Object> maxRow = ctx.db.one(ctx.sql("diagnosis.ruleList.maxOrder"));
            int next = ((Number) maxRow.get("m")).intValue() + 1;
            long id = ctx.db.insert(
                    ctx.sql("diagnosis.ruleList.insert"),
                    Arrays.asList(scope == null ? "ALL" : scope, name, keywords, DiagSupport.text(body.get("advice")),
                            next, Boolean.parseBoolean(String.valueOf(body.getOrDefault("enabled", true))) ? 1 : 0));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        DiagSupport.ensureRules(ctx);
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("diagnosis.ruleList.list"), List.of());
        return ctx.ok(rows);
    }
}
