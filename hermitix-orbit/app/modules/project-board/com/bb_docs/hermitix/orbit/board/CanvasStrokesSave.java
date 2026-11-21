package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.Map;

/**
 * 存便签墙的**手绘层**（`PUT .../canvases/{id}/strokes`，需 `todo:edit`）。入参 `{strokes: [...]}`，**整层替换**。
 *
 * <p>前端每次画完一笔 / 擦掉一笔都发一次（笔迹不多，整存简单可靠）。</p>
 */
public class CanvasStrokesSave implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Long canvasId = BoardSupport.canvasId(ctx, projectId, ctx.pathId());
        if (canvasId == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        String strokes = JSON.writeValueAsString(ctx.request.body().get("strokes"));
        String now = ctx.now();
        int updated = ctx.db.execute(
                ctx.sql("project-board.canvasDraw.updateStrokes"),
                Arrays.asList(strokes, now, canvasId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("project-board.canvasDraw.insertStrokes"),
                    Arrays.asList(canvasId, strokes, now));
        }
        return ctx.ok(Map.of("saved", true));
    }
}
