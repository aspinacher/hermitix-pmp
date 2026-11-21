package com.bb_docs.hermitix.orbit.testcase;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 用例列表：分页 + 关键词（名称 / 描述）。
 *
 * <p>数据按**工作空间**隔离：project_id + work_type 由内核从 URL 解析进 `ctx`——
 * 处理器用 `ctx.requireProjectId()` / `ctx.requireWorkType()` 取，绝不全表查。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class CaseList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("testcase.caseList.where.base");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("testcase.caseList.where.keyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("testcase.caseList.list") + where + ctx.sql("testcase.caseList.list.order"),
                ctx.sql("testcase.caseList.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            row.put("tags", CaseSupport.tagsToList(row.get("tags")));
        }
        return ctx.ok(page);
    }
}
