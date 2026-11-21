package com.bb_docs.hermitix.orbit.spec.security;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 安全用例列表（`GET .../seccases`，需 `spec-security:view`）。数据按工作空间隔离。 */
public class SecCaseList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("spec-security.secCaseList.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("spec-security.secCaseList.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        String module = ctx.request.param("module");
        if (module != null && !module.isEmpty()) {
            where += ctx.sql("spec-security.secCaseList.whereModule");
            params.add(module);
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("spec-security.secCaseList.list") + where + ctx.sql("spec-security.secCaseList.listOrder"),
                ctx.sql("spec-security.secCaseList.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            row.put("tags", SecCaseSupport.tagsToList(row.get("tags")));
        }
        return ctx.ok(page);
    }
}
