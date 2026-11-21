package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 修改项目便签（`PUT .../notes/{id}`，需 `todo:edit`）。入参：content、color。 */
public class NoteUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String content = body.get("content") == null ? null : body.get("content").toString().trim();
        if (content == null || content.isEmpty()) {
            return ctx.error(1001, "便签内容不能为空");
        }

        int rows = ctx.db.execute(
                ctx.sql("project-board.note.update"),
                Arrays.asList(content, BoardSupport.color(body.get("color")), ctx.now(),
                        ctx.pathId(), projectId, workType));
        return rows > 0 ? ctx.ok(Map.of("updated", true)) : ctx.error(1004, "便签不存在");
    }
}
