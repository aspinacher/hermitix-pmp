package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 新建便签墙（`POST .../canvases`，需 `todo:create`；`.../project-canvases` 走 `board:manage:project`）。入参：name。同名（同作用域内）报 1001。 */
public class CanvasCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Object raw = ctx.request.body().get("name");
        String name = raw == null ? null : raw.toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "便签墙名称不能为空");
        }
        String workType = ctx.requireWorkType();
        if (ctx.db.one(ctx.sql("project-board.canvas.idByNameAlive"),
                Arrays.asList(projectId, workType, name)) != null) {
            return ctx.error(1001, "已有同名便签墙：" + name);
        }
        Map<String, Object> max = ctx.db.one(ctx.sql("project-board.canvas.nextOrder"),
                Arrays.asList(projectId, workType));
        int order = max == null ? 0 : ((Number) max.get("next")).intValue();
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("project-board.canvas.insert"),
                Arrays.asList(projectId, workType, name, order, now, now));
        return ctx.ok(Map.of("id", id, "name", name));
    }
}
