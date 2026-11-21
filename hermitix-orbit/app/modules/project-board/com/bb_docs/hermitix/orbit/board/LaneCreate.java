package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 新建阶段（`POST .../lanes`，需 `project:configure`）。
 *
 * <p>同一工作空间必须恰好一个 Done 阶段（isDone=true）——已存在时再建一个返回 1006。</p>
 */
public class LaneCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "阶段名称不能为空");
        }
        boolean isDone = BoardSupport.toBool(body.get("isDone"));
        if (isDone && ctx.db.count(
                ctx.sql("project-board.lane.countDone"),
                Arrays.asList(projectId, workType)) > 0) {
            return ctx.error(1006, "该项目已存在 Done 阶段");
        }

        int orderIndex;
        if (body.get("orderIndex") instanceof Number) {
            orderIndex = ((Number) body.get("orderIndex")).intValue();
        } else {
            Map<String, Object> maxRow = ctx.db.one(
                    ctx.sql("project-board.lane.maxIndex"),
                    Arrays.asList(projectId, workType));
            orderIndex = ((Number) maxRow.get("maxIndex")).intValue() + 1;
        }
        Integer wipLimit = BoardSupport.toIntOrNull(body.get("wipLimit"));
        Object color = body.get("color");
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("project-board.lane.insert"),
                Arrays.asList(projectId, workType, name, isDone ? 1 : 0, orderIndex, wipLimit, color, now, now));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("isDone", isDone);
        result.put("orderIndex", orderIndex);
        result.put("wipLimit", wipLimit);
        result.put("color", color);
        return ctx.ok(result);
    }
}
