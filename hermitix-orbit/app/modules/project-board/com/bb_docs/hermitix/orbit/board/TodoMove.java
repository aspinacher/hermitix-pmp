package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 卡片拖拽落位（`PATCH .../todos/{id}/move`，需 `todo:move`）。
 *
 * <p>入参 `{laneId, rank, version}`；版本不一致返回 1005（乐观并发）；落到 Done 阶段记 doneAt。</p>
 */
public class TodoMove implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.todo.getForMove"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "卡片不存在");
        }

        Map<String, Object> body = ctx.request.body();
        long version = ((Number) row.get("version")).longValue();
        if (body.get("version") instanceof Number && ((Number) body.get("version")).longValue() != version) {
            return ctx.error(1005, "卡片已被他人移动，请刷新后重试");
        }

        long laneId = body.get("laneId") instanceof Number ? ((Number) body.get("laneId")).longValue() : -1L;
        Map<String, Object> lane = ctx.db.one(
                ctx.sql("project-board.lane.getWithName"),
                Arrays.asList(laneId, projectId, workType));
        if (lane == null) {
            return ctx.error(1004, "阶段不存在");
        }
        laneId = ((Number) lane.get("id")).longValue();

        double rank = body.get("rank") instanceof Number
                ? ((Number) body.get("rank")).doubleValue() : ((Number) row.get("rank")).doubleValue();
        String now = ctx.now();
        String doneAt = BoardSupport.toBool(lane.get("isDone")) ? now : null;

        ctx.db.execute(
                ctx.sql("project-board.todo.move"),
                Arrays.asList(laneId, rank, doneAt, now, id));

        // 活动流：跨阶段才记「从 X 移到 Y」，同阶段只是排序就不记（免得刷屏）
        long oldLaneId = ((Number) row.get("laneId")).longValue();
        if (oldLaneId != laneId) {
            Map<String, Object> oldLane = ctx.db.one(
                    ctx.sql("project-board.lane.name"), Arrays.asList(oldLaneId));
            String from = oldLane == null ? "?" : String.valueOf(oldLane.get("name"));
            String detail = "从「" + from + "」移到「" + lane.get("name") + "」";
            BoardSupport.recordActivity(ctx, id, "MOVED", detail);
            BoardSupport.publishTodo(ctx, "todo.moved", id, null, detail);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("key", BoardSupport.key((String) ctx.project.get("slug"), id));
        result.put("laneId", laneId);
        result.put("rank", rank);
        result.put("version", version + 1);
        result.put("doneAt", doneAt);
        return ctx.ok(result);
    }
}
