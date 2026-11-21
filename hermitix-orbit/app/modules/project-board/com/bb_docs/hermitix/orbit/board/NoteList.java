package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 项目便签列表（`GET .../notes` / `.../project-notes`，需 `board:view` / `board:view:project`）。
 *
 * <p>两个作用域是**两种查看方式**：`.../notes` 只看**当前工作类型**；`.../project-notes` 是
 * **「当前项目」只读视图**——按画布取出本项目任一工作类型下的便签（便签墙只能建在个人或工作类型下，
 * 项目视图是把各工作类型的画布聚合来看）。可选 `canvas=<id>`。</p>
 */
public class NoteList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String selectBase = ctx.sql("project-board.note.selectBase");

        if (BoardSupport.projectScope(ctx)) {
            // 「当前项目」：按画布取（画布可属于本项目任一工作类型），只读
            Long canvasId = BoardSupport.canvasIdInProject(ctx, projectId, ctx.request.param("canvas"));
            if (canvasId == null) {
                return ctx.error(1004, "便签墙不存在");
            }
            return ctx.ok(ctx.db.list(selectBase
                            + ctx.sql("project-board.note.listProject"),
                    Arrays.asList(projectId, canvasId)));
        }

        List<Object> params = new ArrayList<>(Arrays.asList(projectId, ctx.requireWorkType()));
        String where = ctx.sql("project-board.note.listWhere");
        Long canvasId = BoardSupport.toLongOrNull(ctx.request.param("canvas"));
        if (canvasId != null) {
            where += ctx.sql("project-board.note.listWhere.canvas");
            params.add(canvasId);
        }
        return ctx.ok(ctx.db.list(selectBase + where + ctx.sql("project-board.note.listOrder"), params));
    }
}
