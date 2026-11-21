package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 重命名便签墙（`PUT .../canvases/{id}` / `.../project-canvases/{id}`，需 `todo:edit` / `board:manage:project`）。入参：name；与同作用域下的其它画布同名报 1001。 */
public class CanvasUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = ctx.pathId();
        if (BoardSupport.canvasId(ctx, projectId, id) == null) {
            return ctx.error(1004, "便签墙不存在");
        }
        // 作用域跟着请求路径走（项目级 / 工作类型级），重名只在**同一作用域**里比
        String workType = BoardSupport.scopeWorkType(ctx);
        Object raw = ctx.request.body().get("name");
        String name = raw == null ? null : raw.toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "便签墙名称不能为空");
        }
        if (ctx.db.one(ctx.sql("project-board.canvas.idByNameAliveExcl"),
                Arrays.asList(projectId, workType, name, id)) != null) {
            return ctx.error(1001, "已有同名便签墙：" + name);
        }
        ctx.db.execute(ctx.sql("project-board.canvas.rename"),
                Arrays.asList(name, ctx.now(), id));
        return ctx.ok(Map.of("id", id, "name", name));
    }
}
