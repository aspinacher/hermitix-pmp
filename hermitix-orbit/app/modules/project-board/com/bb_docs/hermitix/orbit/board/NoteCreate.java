package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 新建项目便签（`POST .../notes`，需 `todo:create`）。入参：content、color、x、y、w、h、**canvasId**（所属便签墙）。
 *
 * <p>便签的坐标与大小存**扩展表** `pm_note_box`、所属便签墙存 **`pm_note_canvas`**（都遵循「建表只建不改」）。
 * `canvasId` 非法 / 未传时落到本工作空间的**默认便签墙**（没有就建一个）。</p>
 */
public class NoteCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String content = body.get("content") == null ? null : body.get("content").toString().trim();
        if (content == null || content.isEmpty()) {
            return ctx.error(1001, "便签内容不能为空");
        }
        Long canvasId = BoardSupport.canvasId(ctx, projectId, body.get("canvasId"));
        if (canvasId == null) {
            canvasId = BoardSupport.defaultCanvasId(ctx, projectId, workType);
        }

        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("project-board.note.insert"),
                Arrays.asList(projectId, workType, content, BoardSupport.color(body.get("color")),
                        ctx.user == null ? null : ctx.user.get("username"), now, now));
        // 画布坐标与大小（扩展表；缺省 0,0,220,140）
        ctx.db.insert(ctx.sql("project-board.noteBox.insert"),
                Arrays.asList(id, number(body.get("x")), number(body.get("y")),
                        body.get("w") instanceof Number ? ((Number) body.get("w")).doubleValue() : 220d,
                        body.get("h") instanceof Number ? ((Number) body.get("h")).doubleValue() : 140d));
        // 归属哪个便签墙（扩展表）
        ctx.db.insert(ctx.sql("project-board.noteCanvas.insert"),
                Arrays.asList(id, canvasId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }

    /** 数字归一化：非数字/null 记为 0。 */
    static double number(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0d;
    }
}
