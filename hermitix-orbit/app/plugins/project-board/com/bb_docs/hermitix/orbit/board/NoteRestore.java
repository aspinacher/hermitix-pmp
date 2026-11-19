package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * **恢复**一条软删的便签（`POST .../notes/{id}/restore`，需 `todo:delete`——与删除同权限）。
 *
 * <p>删除交互是「**直接删 + 撤销条**」（无确认弹窗）：误删后点撤销条调本接口，
 * 把 {@code is_deleted} 翻回 0——坐标 / 大小 / 画布归属都还在扩展表里，无需重建。
 * 只能恢复本工作空间的便签；已彻底删除（数据不在）时 1004。</p>
 */
public class NoteRestore implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        int rows = ctx.db.execute(
                ctx.sql("project-board.note.restore"),
                Arrays.asList(ctx.now(), ctx.pathId(), projectId, workType));
        return rows > 0 ? ctx.ok(Map.of("restored", true)) : ctx.error(1004, "便签不存在（或未处于删除态）");
    }
}
