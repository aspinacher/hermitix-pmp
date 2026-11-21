package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 个人便签列表（`GET /api/v1/me/notes?canvas={id}`，登录即可）。
 *
 * <p>便签是**个人工具**：只有本人能读写自己的——所有 SQL 都带 {@code user_id = 当前用户}。</p>
 *
 * <p>**多画布**：个人作用域下可以有多个便签墙（见 {@link NoteCanvasList}）——带 {@code canvas}
 * 参数时只列该画布的便签；**不带参数时列「默认画布」**= 没有归属记录（{@code note_note_canvas}
 * 里没有行）的便签。每条便签带上它的 {@code canvasId}（null = 默认画布），界面据此显示归属。</p>
 */
public class NoteList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        String canvas = ctx.request.param("canvas");
        String where;
        java.util.List<Object> params = new java.util.ArrayList<>(Arrays.asList(userId));
        if (canvas == null || canvas.isEmpty()) {
            // 默认画布：没有归属记录的便签
            where = ctx.sql("note.list.whereDefault");
        } else {
            where = ctx.sql("note.list.whereCanvas");
            params.add(Long.parseLong(canvas));
        }
        return ctx.ok(ctx.db.list(
                ctx.sql("note.list.base") + where + ctx.sql("note.list.order"),
                params));
    }
}
