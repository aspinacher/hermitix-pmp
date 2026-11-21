package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除阶段（`DELETE .../lanes/{laneId}`，需 `project:configure`）。
 * 删除唯一的 Done 阶段返回 1006；否则连同该阶段下的卡片一并删除。
 */
public class LaneDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long laneId = ctx.pathId("laneId");

        Map<String, Object> lane = ctx.db.one(
                ctx.sql("project-board.lane.getById"),
                Arrays.asList(laneId, projectId, workType));
        if (lane == null) {
            return ctx.error(1004, "阶段不存在");
        }
        if (BoardSupport.toBool(lane.get("isDone"))) {
            long doneCount = ctx.db.count(
                    ctx.sql("project-board.lane.countDone"),
                    Arrays.asList(projectId, workType));
            if (doneCount <= 1) {
                return ctx.error(1006, "项目必须保留一个 Done 阶段");
            }
        }

        ctx.db.execute(ctx.sql("project-board.todo.deleteByLane"),
                Arrays.asList(laneId, projectId, workType));
        ctx.db.execute(ctx.sql("project-board.lane.delete"),
                Arrays.asList(laneId, projectId, workType));
        return ctx.ok(Map.of("deleted", true));
    }
}
