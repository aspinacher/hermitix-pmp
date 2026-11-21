package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除卡片评论（`DELETE .../todos/{id}/comments/{commentId}`，`todo:comment`）——软删，**仅作者本人**可删。
 */
public class TodoCommentItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long todoId = ctx.pathId();
        long commentId = ctx.pathId("commentId");

        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.todoComment.getOwned"),
                Arrays.asList(commentId, todoId, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "评论不存在");
        }
        String me = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        if (me == null || !me.equals(row.get("author"))) {
            return ctx.error(1003, "只能删除自己的评论");
        }
        ctx.db.execute(ctx.sql("project-board.todoComment.softDelete"), Arrays.asList(commentId));
        return ctx.ok(Map.of("deleted", 1));
    }
}
