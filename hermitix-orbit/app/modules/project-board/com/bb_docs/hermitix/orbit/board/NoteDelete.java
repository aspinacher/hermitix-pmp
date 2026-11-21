package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除项目便签（`DELETE .../notes/{id}`，需 `todo:delete`）；软删（置 `is_deleted = 1`）。 */
public class NoteDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        ctx.db.execute(
                ctx.sql("project-board.note.softDelete"),
                Arrays.asList(ctx.now(), ctx.pathId(), projectId, workType));
        return ctx.ok(Map.of("deleted", true));
    }
}
