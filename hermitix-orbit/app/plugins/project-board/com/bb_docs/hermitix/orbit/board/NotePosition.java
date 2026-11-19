package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 移动 / 缩放项目便签（`PUT .../notes/{id}/position`，需 `todo:create`）：便签墙式画布的拖拽落位与缩放。
 *
 * <p>坐标与大小写**扩展表** `pm_note_box`（存在则 update、否则 insert）。便签必须属于**本作用域**且未删。</p>
 */
public class NotePosition implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> note = ctx.db.one(
                ctx.sql("project-board.note.idExists"),
                Arrays.asList(id, projectId, workType));
        if (note == null) {
            return ctx.error(1004, "便签不存在");
        }

        Map<String, Object> body = ctx.request.body();
        double x = NoteCreate.number(body.get("x"));
        double y = NoteCreate.number(body.get("y"));
        double w = body.get("w") instanceof Number ? ((Number) body.get("w")).doubleValue() : 220d;
        double h = body.get("h") instanceof Number ? ((Number) body.get("h")).doubleValue() : 140d;
        int updated = ctx.db.execute(ctx.sql("project-board.noteBox.update"),
                Arrays.asList(x, y, w, h, id));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("project-board.noteBox.insert"),
                    Arrays.asList(id, x, y, w, h));
        }
        return ctx.ok(Map.of("moved", true));
    }
}
