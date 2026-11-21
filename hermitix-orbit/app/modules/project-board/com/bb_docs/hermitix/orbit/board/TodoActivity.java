package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 卡片活动流（`GET .../todos/{id}/activity`，`board:view`）——按时间**倒序**返回该卡片的活动。
 *
 * <p>活动由写入侧记录（新建 / 移动 / 编辑 / 评论 / 归档…，见 {@link BoardSupport#recordActivity}）。</p>
 */
public class TodoActivity implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long todoId = ctx.pathId();

        if (ctx.db.one(ctx.sql("project-board.todo.idExists"),
                Arrays.asList(todoId, projectId, workType)) == null) {
            return ctx.error(1004, "卡片不存在");
        }
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.todoActivity.list"),
                Arrays.asList(todoId));
        return ctx.ok(rows);
    }
}
