package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除个人便签（`DELETE /api/v1/me/notes/{id}`，登录即可）——**软删**；他人便签删不动。
 *
 * <p>删除交互是「**直接删 + 撤销条**」（无确认弹窗，见 NoteWall）：这里把便签记进
 * {@code note_deleted} 扩展表（有行 = 删除态）；误删后点撤销条调 {@link NoteRestore} 恢复。
 * 真正的物理删除发生在「一键清空 / 删除画布」时（那里没有撤销条）。</p>
 */
public class NoteDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("note.exists"), Arrays.asList(id, userId)) == null) {
            return ctx.error(1004, "便签不存在");
        }
        // 幂等由 SQL 的 insert ignore 保证（方言分层：mysql 侧覆盖同 key），不必先查后插
        ctx.db.insert(ctx.sql("note.deleted.insert"),
                Arrays.asList(id, ctx.now()));
        return ctx.ok(Map.of("deleted", true));
    }
}
