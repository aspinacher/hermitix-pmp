package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 清空个人便签（`DELETE /api/v1/me/notes[?canvas={id}]`，登录即可）——「一键清空」。
 *
 * <p>带 {@code canvas} 参数时只清**该画布**的便签（多画布后「清空」只作用于当前画布）；
 * 不带参数清本人**全部**便签。逐条删归属与坐标（扩展表），再删主表。只动本人数据。</p>
 */
public class NoteClear implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        String canvas = ctx.request.param("canvas");
        // 收集要删的便签 id：带 canvas → 该画布的；不带 canvas → 本人**全部**便签
        java.util.List<Map<String, Object>> targets;
        if (canvas == null || canvas.isEmpty()) {
            targets = ctx.db.list(ctx.sql("note.idsByUser"), Arrays.asList(userId));
        } else {
            targets = ctx.db.list(
                    ctx.sql("note.clear.canvasIds"),
                    Arrays.asList(userId, Long.parseLong(canvas)));
        }
        int removed = 0;
        for (Map<String, Object> row : targets) {
            long noteId = ((Number) row.get("id")).longValue();
            // 物理删除（清空没有撤销条）：删除态、归属、坐标、分组标签、主表一起清
            ctx.db.execute(ctx.sql("note.deleted.delete"), Arrays.asList(noteId));
            ctx.db.execute(ctx.sql("note.noteCanvas.delete"), Arrays.asList(noteId));
            ctx.db.execute(ctx.sql("note.pos.delete"), Arrays.asList(noteId));
            ctx.db.execute(ctx.sql("note.tag.delete"), Arrays.asList(noteId));
            removed += ctx.db.execute(ctx.sql("note.delete"), Arrays.asList(noteId, userId));
        }
        return ctx.ok(Map.of("removed", removed));
    }
}
