package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 移动 / 缩放个人便签（`PUT /api/v1/me/notes/{id}/box`，登录即可）：入参 `{x, y, w, h}`（画布坐标与大小）。 */
public class NoteBox implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("note.exists"), Arrays.asList(id, userId)) == null) {
            return ctx.error(1004, "便签不存在");
        }
        Map<String, Object> body = ctx.request.body();
        double x = NoteCreate.num(body.get("x"));
        double y = NoteCreate.num(body.get("y"));
        double w = body.get("w") instanceof Number ? ((Number) body.get("w")).doubleValue() : 220d;
        double h = body.get("h") instanceof Number ? ((Number) body.get("h")).doubleValue() : 140d;

        int updated = ctx.db.execute(ctx.sql("note.pos.update"),
                Arrays.asList(x, y, w, h, id));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("note.pos.insert"),
                    Arrays.asList(id, x, y, w, h));
        }
        return ctx.ok(Map.of("saved", true));
    }
}
