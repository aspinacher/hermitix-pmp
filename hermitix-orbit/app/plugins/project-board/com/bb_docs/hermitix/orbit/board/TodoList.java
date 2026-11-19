package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 卡片列表（`GET .../todos`，需 `board:view`）——分页 + 过滤（laneId、keyword）。 */
public class TodoList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String prefix = (String) ctx.project.get("slug");

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("project-board.todo.listWhere");
        String laneIdRaw = ctx.request.param("laneId");
        if (laneIdRaw != null && laneIdRaw.matches("\\d+")) {
            where += ctx.sql("project-board.todo.listWhere.lane");
            params.add(Long.parseLong(laneIdRaw));
        }
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("project-board.todo.listWhere.keyword");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("project-board.todo.list") + where + ctx.sql("project-board.todo.listOrder"),
                ctx.sql("project-board.todo.listCount") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            row.put("key", BoardSupport.key(prefix, row.get("id")));
            row.put("tags", BoardSupport.tagsToList(row.get("tags")));
        }
        return ctx.ok(page);
    }
}
