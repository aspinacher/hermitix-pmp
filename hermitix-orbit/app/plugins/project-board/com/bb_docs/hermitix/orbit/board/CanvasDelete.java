package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除便签墙（`DELETE .../canvases/{id}`，需 `todo:delete`）。
 *
 * <p>画布本身**硬删**（这样它的名字能被重新使用，唯一名索引不会挡住新建）；画布下的便签**软删**
 * （与单条删除一致），并清掉归属行。</p>
 */
public class CanvasDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = ctx.pathId();
        if (BoardSupport.canvasId(ctx, projectId, id) == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        String now = ctx.now();
        ctx.db.execute(ctx.sql("project-board.note.softDeleteByCanvas"),
                Arrays.asList(now, id));
        ctx.db.execute(ctx.sql("project-board.noteCanvas.deleteByCanvas"), Arrays.asList(id));
        ctx.db.execute(ctx.sql("project-board.canvas.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }
}
