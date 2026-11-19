package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 更新阶段（`PUT .../lanes/{laneId}`，需 `project:configure`）。
 * 破坏「恰好一个 Done 阶段」的改动返回 1006。orderIndex / wipLimit / color 未提交则保留原值。
 */
public class LaneUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long laneId = ctx.pathId("laneId");

        Map<String, Object> lane = ctx.db.one(
                ctx.sql("project-board.lane.getDetail"),
                Arrays.asList(laneId, projectId, workType));
        if (lane == null) {
            return ctx.error(1004, "阶段不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "阶段名称不能为空");
        }

        boolean newDone = BoardSupport.toBool(body.get("isDone"));
        boolean wasDone = BoardSupport.toBool(lane.get("isDone"));
        if (newDone != wasDone) {
            long others = ctx.db.count(
                    ctx.sql("project-board.lane.countDoneExcl"),
                    Arrays.asList(projectId, workType, laneId));
            // 新增一个 Done（已有别的）或取消唯一 Done（会变成 0 个）都不允许
            if (newDone && others > 0) {
                return ctx.error(1006, "该项目已存在 Done 阶段");
            }
            if (!newDone && others == 0) {
                return ctx.error(1006, "项目必须保留一个 Done 阶段");
            }
        }

        int orderIndex = body.get("orderIndex") instanceof Number
                ? ((Number) body.get("orderIndex")).intValue() : ((Number) lane.get("orderIndex")).intValue();
        Integer wipLimit = body.containsKey("wipLimit")
                ? BoardSupport.toIntOrNull(body.get("wipLimit")) : BoardSupport.toIntOrNull(lane.get("wipLimit"));
        String color = body.containsKey("color")
                ? (body.get("color") == null ? null : body.get("color").toString())
                : (lane.get("color") == null ? null : lane.get("color").toString());

        ctx.db.execute(ctx.sql("project-board.lane.update"),
                Arrays.asList(name, newDone ? 1 : 0, orderIndex, wipLimit, color, ctx.now(), laneId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", laneId);
        result.put("name", name);
        result.put("isDone", newDone);
        result.put("orderIndex", orderIndex);
        result.put("wipLimit", wipLimit);
        result.put("color", color);
        return ctx.ok(result);
    }
}
