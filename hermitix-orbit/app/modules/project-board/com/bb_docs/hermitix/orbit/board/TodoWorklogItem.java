package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除工时登记（`DELETE .../todos/{id}/worklogs/{worklogId}`，`todo:worklog`）——软删，**仅登记人本人**可删。
 */
public class TodoWorklogItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long todoId = ctx.pathId();
        long worklogId = ctx.pathId("worklogId");

        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.todoWorklog.getOwned"),
                Arrays.asList(worklogId, todoId, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "工时记录不存在");
        }
        String me = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        if (me == null || !me.equals(row.get("author"))) {
            return ctx.error(1003, "只能删除自己的工时记录");
        }
        ctx.db.execute(ctx.sql("project-board.todoWorklog.softDelete"), Arrays.asList(worklogId));
        return ctx.ok(Map.of("deleted", 1));
    }
}
