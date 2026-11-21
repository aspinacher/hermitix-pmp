package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读便签墙的**手绘层**（`GET .../canvases/{id}/strokes`，需 `board:view`）。
 *
 * <p>笔迹是矢量（每笔：颜色 + 粗细 + 世界坐标点串），整块画布一份，存 `pm_canvas_draw.strokes`（JSON 文本）。
 * 与便签同一画布：笔迹在底层、便签在它上面——这就是「画板并入便签墙」后的形态。</p>
 */
public class CanvasStrokesGet implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        // 「当前项目」视图是只读聚合：画布可属于本项目任一工作类型；工作类型视图只认本类型
        Long canvasId = BoardSupport.projectScope(ctx)
                ? BoardSupport.canvasIdInProject(ctx, projectId, ctx.pathId())
                : BoardSupport.canvasId(ctx, projectId, ctx.pathId());
        if (canvasId == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.canvasDraw.getStrokes"), Arrays.asList(canvasId));
        Object strokes = row == null || row.get("strokes") == null ? List.of()
                : JSON.readValue(row.get("strokes").toString(), List.class);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strokes", strokes);
        return ctx.ok(result);
    }
}
