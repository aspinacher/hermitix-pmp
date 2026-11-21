package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 看板公开分享的**匿名只读**读取（`GET /api/v1/public/board/{token}`，匿名放行）。
 *
 * <p>按 token 反查「项目 × 工作类型」，返回该看板的阶段与卡片（**只读、只给展示字段**）：
 * 不含评论、活动、内网地址等敏感内容。分享被撤销（token 不存在）即 404。</p>
 */
public class BoardSharePublic implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        if (token == null || token.isEmpty()) {
            return ctx.error(1004, "缺少分享标识");
        }
        Map<String, Object> share = ctx.db.one(
                ctx.sql("project-board.share.byToken"),
                Arrays.asList(token));
        if (share == null) {
            return ctx.error(1004, "分享不存在或已取消");
        }
        long projectId = ((Number) share.get("projectId")).longValue();
        String workType = String.valueOf(share.get("workType"));

        Map<String, Object> project = ctx.db.one(
                ctx.sql("project-board.project.nameSlug"), Arrays.asList(projectId));
        String projectName = project == null ? "—" : String.valueOf(project.get("name"));
        String prefix = project == null ? "" : String.valueOf(project.get("slug"));

        List<Map<String, Object>> lanes = ctx.db.list(
                ctx.sql("project-board.lane.publicList"),
                Arrays.asList(projectId, workType));
        List<Map<String, Object>> todos = ctx.db.list(
                ctx.sql("project-board.todo.publicList"),
                Arrays.asList(projectId, workType));

        Map<Long, List<Map<String, Object>>> byLane = new LinkedHashMap<>();
        List<Map<String, Object>> publicLanes = new ArrayList<>();
        for (Map<String, Object> lane : lanes) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("name", lane.get("name"));
            view.put("isDone", BoardSupport.toBool(lane.get("isDone")));
            view.put("color", lane.get("color"));
            List<Map<String, Object>> bucket = new ArrayList<>();
            view.put("todos", bucket);
            publicLanes.add(view);
            byLane.put(((Number) lane.get("id")).longValue(), bucket);
        }
        for (Map<String, Object> todo : todos) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("key", BoardSupport.key(prefix, todo.get("id")));
            view.put("title", todo.get("title"));
            view.put("description", todo.get("description"));
            view.put("priority", todo.get("priority"));
            view.put("assignee", todo.get("assignee"));
            view.put("tags", BoardSupport.tagsToList(todo.get("tags")));
            List<Map<String, Object>> bucket = byLane.get(((Number) todo.get("laneId")).longValue());
            if (bucket != null) {
                bucket.add(view);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("projectName", projectName);
        result.put("workType", workType);
        result.put("lanes", publicLanes);
        return ctx.ok(result);
    }
}
