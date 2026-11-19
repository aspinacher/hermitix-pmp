package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 清空某个**便签墙**里的全部便签（`DELETE .../notes?canvas=<id>`，需 `todo:delete`）——「一键清空」。
 *
 * <p>软删（置 `is_deleted = 1`），与单条删除一致；只作用于指定的便签墙（画布须属于**本作用域**）。</p>
 */
public class NoteClear implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Long canvasId = BoardSupport.canvasId(ctx, projectId, ctx.request.param("canvas"));
        if (canvasId == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        int removed = ctx.db.execute(
                ctx.sql("project-board.note.softDeleteByCanvas"),
                Arrays.asList(ctx.now(), canvasId));
        return ctx.ok(Map.of("removed", removed));
    }
}
