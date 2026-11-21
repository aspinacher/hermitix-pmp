package com.bb_docs.hermitix.orbit.spec.automation;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 自动化脚本列表（`GET .../scripts`，需 `spec-automation:view`）。数据按工作空间隔离。 */
public class ScriptList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("spec-automation.scriptList.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("spec-automation.scriptList.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        String module = ctx.request.param("module");
        if (module != null && !module.isEmpty()) {
            where += ctx.sql("spec-automation.scriptList.whereModule");
            params.add(module);
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("spec-automation.scriptList.list") + where + ctx.sql("spec-automation.scriptList.listOrder"),
                ctx.sql("spec-automation.scriptList.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            row.put("tags", ScriptSupport.tagsToList(row.get("tags")));
        }
        return ctx.ok(page);
    }
}
