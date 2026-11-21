package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * **恢复**一条软删的个人便签（`POST /api/v1/me/notes/{id}/restore`，登录即可）。
 *
 * <p>删除交互是「**直接删 + 撤销条**」（无确认弹窗，见 NoteWall）：误删后点撤销条调本接口，
 * 把 {@code note_deleted} 扩展表里的删除态行清掉——便签的正文 / 颜色 / 坐标 / 画布归属都还在，
 * 无需重建。只能恢复本人的便签；未处于删除态时 1004。</p>
 */
public class NoteRestore implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        long id = ctx.pathId();
        // 只动本人便签的删除态（note_deleted 无 user 列，join 主表校验归属）
        int rows = ctx.db.execute(ctx.sql("note.restore.delete"), Arrays.asList(id, userId));
        return rows > 0 ? ctx.ok(Map.of("restored", true)) : ctx.error(1004, "便签不存在（或未处于删除态）");
    }
}
