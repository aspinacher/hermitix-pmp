package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新建卡片（`POST .../todos`，需 `todo:create`）。
 * 入参：laneId、title（可选 description / priority / assignee / tags / rank）；rank 未给则排到阶段末尾。
 */
public class TodoCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String title = body.get("title") == null ? null : body.get("title").toString().trim();
        if (title == null || title.isEmpty()) {
            return ctx.error(1001, "卡片标题不能为空");
        }

        long laneId = body.get("laneId") instanceof Number ? ((Number) body.get("laneId")).longValue() : -1L;
        Map<String, Object> lane = ctx.db.one(
                ctx.sql("project-board.lane.idExists"),
                Arrays.asList(laneId, projectId, workType));
        if (lane == null) {
            return ctx.error(1004, "阶段不存在");
        }
        laneId = ((Number) lane.get("id")).longValue();

        double rank;
        if (body.get("rank") instanceof Number) {
            rank = ((Number) body.get("rank")).doubleValue();
        } else {
            Map<String, Object> maxRow = ctx.db.one(
                    ctx.sql("project-board.todo.maxRank"),
                    Arrays.asList(projectId, workType, laneId));
            rank = ((Number) maxRow.get("maxRank")).doubleValue() + 1024d;
        }

        Object priority = body.get("priority");
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(laneId);
        params.add(title);
        params.add(body.get("description"));
        params.add(priority == null || priority.toString().isEmpty() ? "MEDIUM" : priority);
        params.add(body.get("assignee"));
        params.add(BoardSupport.joinTags(body.get("tags")));
        params.add(rank);
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(
                ctx.sql("project-board.todo.insert"),
                params);

        BoardSupport.recordActivity(ctx, id, "CREATED", "创建了卡片");
        BoardSupport.publishTodo(ctx, "todo.created", id, title, null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("key", BoardSupport.key((String) ctx.project.get("slug"), id));
        result.put("laneId", laneId);
        result.put("rank", rank);
        result.put("version", 1);
        return ctx.ok(result);
    }
}
