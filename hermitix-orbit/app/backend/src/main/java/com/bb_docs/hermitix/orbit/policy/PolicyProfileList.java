package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 测试规范档列表（`GET /api/v1/policies` 平台级 / `GET /api/v1/projects/{slug}/{type}/policies` 项目级）。 */
public class PolicyProfileList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("policy.profile.where");
        if (ctx.project != null) {
            where += ctx.sql("policy.profile.whereProject");
            params.add(ctx.project.get("id"));
        }
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("policy.profile.whereKeyword");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("policy.profile.list") + where + ctx.sql("policy.profile.listOrder"),
                ctx.sql("policy.profile.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
