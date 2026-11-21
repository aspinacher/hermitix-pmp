package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 个人**便签墙（画布）**的列表与新建（`GET/POST /api/v1/me/note-canvases`，登录即可）。
 *
 * <p>个人作用域下也可以有**多个**便签墙：便签归属哪个画布存扩展表 {@code note_note_canvas}
 * （1:1）；**没有归属记录的便签 = 默认画布**（列表查询用 left join，无需回填老数据）。
 * 同名（同一人）报 1001；删除走 DELETE（见 {@link NoteCanvasDelete}），画布里的便签一并删除。</p>
 */
public class NoteCanvasList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            // 每行带 noteCount（墙里的便签数，软删/删除态的不算）——便签墙入口是**列表页**，点一个墙才进画布
            return ctx.ok(ctx.db.list(
                    ctx.sql("note.canvas.list"),
                    Arrays.asList(userId)));
        }
        // POST：新建
        Object raw = ctx.request.body().get("name");
        String name = raw == null ? null : raw.toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "便签墙名称不能为空");
        }
        if (ctx.db.one(ctx.sql("note.canvas.exists"),
                Arrays.asList(userId, name)) != null) {
            return ctx.error(1001, "已有同名便签墙：" + name);
        }
        Map<String, Object> max = ctx.db.one(
                ctx.sql("note.canvas.next"),
                Arrays.asList(userId));
        int order = max == null ? 0 : ((Number) max.get("next")).intValue();
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("note.canvas.insert"),
                Arrays.asList(userId, name, order, now, now));
        return ctx.ok(Map.of("id", id, "name", name));
    }
}
