package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除卡片（`DELETE .../todos/{id}`，需 `todo:delete`）——软删除。 */
public class TodoDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        int changed = ctx.db.execute(
                ctx.sql("project-board.todo.softDeleteById"),
                Arrays.asList(ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "卡片不存在");
        }
        // 广播看板域事件：在线看板据此把卡片移除
        BoardSupport.publishTodo(ctx, "todo.deleted", id, null, null);
        return ctx.ok(Map.of("deleted", true));
    }
}
