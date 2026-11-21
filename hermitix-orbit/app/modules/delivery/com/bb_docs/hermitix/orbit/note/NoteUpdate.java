package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 修改本人一条便签（`PUT /api/v1/me/notes/{id}`，登录即可）。 */
public class NoteUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        Map<String, Object> body = ctx.request.body();
        String content = body.get("content") == null ? null : body.get("content").toString().trim();
        if (content == null || content.isEmpty()) {
            return ctx.error(1001, "便签内容不能为空");
        }
        int rows = ctx.db.execute(
                ctx.sql("note.update"),
                Arrays.asList(content, NoteCreate.color(body.get("color")), ctx.now(), ctx.pathId(), userId));
        return rows > 0 ? ctx.ok(Map.of("updated", true)) : ctx.error(1004, "便签不存在");
    }
}
