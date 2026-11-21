package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 个人**便签墙（画布）**的重命名与删除（`PUT/DELETE /api/v1/me/note-canvases/{id}`，登录即可）。
 *
 * <p>改名走 PUT（同名报 1001）；删除走 DELETE——**画布里的便签一并删除**（与工作类型级画布同语义），
 * 归属记录随主键一起清掉。只能删自己的画布（SQL 都带 {@code user_id}）。</p>
 */
public class NoteCanvasDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(
                ctx.sql("note.canvas.selectName"),
                Arrays.asList(id, userId));
        if (row == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        if ("DELETE".equals(method)) {
            String now = ctx.now();
            // 画布里的便签一并删除（先收便签 id，再删归属与便签、位置）
            java.util.List<Map<String, Object>> notes = ctx.db.list(
                    ctx.sql("note.canvas.noteIds"),
                    Arrays.asList(id));
            for (Map<String, Object> note : notes) {
                long noteId = ((Number) note.get("noteId")).longValue();
                ctx.db.execute(ctx.sql("note.deleted.delete"), Arrays.asList(noteId));
                ctx.db.execute(ctx.sql("note.noteCanvas.delete"), Arrays.asList(noteId));
                ctx.db.execute(ctx.sql("note.pos.delete"), Arrays.asList(noteId));
                ctx.db.execute(ctx.sql("note.tag.delete"), Arrays.asList(noteId));
                ctx.db.execute(ctx.sql("note.delete"), Arrays.asList(noteId, userId));
            }
            // 画布本身软删（is_deleted=1）：与工作类型级画布同口径
            ctx.db.execute(ctx.sql("note.canvas.softDelete"),
                    Arrays.asList(now, id, userId));
            return ctx.ok(Map.of("deleted", true));
        }
        // PUT：重命名
        Object raw = ctx.request.body().get("name");
        String name = raw == null ? null : raw.toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "便签墙名称不能为空");
        }
        if (ctx.db.one(ctx.sql("note.canvas.renameExists"),
                Arrays.asList(userId, name, id)) != null) {
            return ctx.error(1001, "已有同名便签墙：" + name);
        }
        ctx.db.execute(ctx.sql("note.canvas.rename"),
                Arrays.asList(name, ctx.now(), id, userId));
        return ctx.ok(Map.of("id", id));
    }
}
