package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 更新卡片（`PUT .../todos/{id}`，需 `todo:edit`）。
 * 整体替换 title/description/priority/assignee/tags；带 version 则做乐观并发校验，不一致返回 1005。
 */
public class TodoUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.todo.idVersion"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "卡片不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String title = body.get("title") == null ? null : body.get("title").toString().trim();
        if (title == null || title.isEmpty()) {
            return ctx.error(1001, "卡片标题不能为空");
        }

        long current = ((Number) row.get("version")).longValue();
        if (body.get("version") instanceof Number && ((Number) body.get("version")).longValue() != current) {
            return ctx.error(1005, "卡片已被他人修改，请刷新后重试");
        }

        ctx.db.execute(
                ctx.sql("project-board.todo.update"),
                Arrays.asList(title, body.get("description"), body.get("priority"), body.get("assignee"),
                        BoardSupport.joinTags(body.get("tags")), ctx.now(), id));

        BoardSupport.recordActivity(ctx, id, "UPDATED", "编辑了卡片");
        BoardSupport.publishTodo(ctx, "todo.updated", id, title, null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("version", current + 1);
        return ctx.ok(result);
    }
}
