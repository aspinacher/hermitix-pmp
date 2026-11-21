package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 违规记录列表（`GET /api/v1/policies/violations` 平台级 / 项目级路径）。 */
public class PolicyViolationList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("policy.violation.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("policy.violation.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        if (ctx.project != null) {
            where += " and project_id = ?";
            params.add(ctx.project.get("id"));
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("policy.violation.list") + where + ctx.sql("policy.violation.listOrder"),
                ctx.sql("policy.violation.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
