package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 看板**导出**（`GET .../board/export`，需 `board:view`）——把当前看板导成**可移植 JSON**（无内部 id）。
 *
 * <p>结构：`{ format, version, exportedAt, projectName, workType, lanes:[{name,isDone,color,todos:[{title,
 * description,priority,assignee,tags}]}] }`。导入见 {@link BoardImport}（同格式）；
 * **项目级**导出（跨工作类型）见 {@link ProjectBoardExport}，它按工作类型复用 {@link #exportLanes}。</p>
 */
public class BoardExport implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("format", "hermitix-orbit.board");
        result.put("version", 1);
        result.put("exportedAt", ctx.now());
        result.put("projectName", ctx.project == null ? null : ctx.project.get("name"));
        result.put("workType", workType);
        result.put("lanes", exportLanes(ctx, projectId, workType));
        return ctx.ok(result);
    }

    /** 导出一个工作空间（项目 × 工作类型）的阶段与卡片（项目级导出按工作类型逐个调它）。 */
    static List<Map<String, Object>> exportLanes(ScriptContext ctx, long projectId, String workType) {
        List<Map<String, Object>> lanes = ctx.db.list(
                ctx.sql("project-board.lane.exportList"),
                Arrays.asList(projectId, workType));
        List<Map<String, Object>> todos = ctx.db.list(
                ctx.sql("project-board.todo.exportList"),
                Arrays.asList(projectId, workType));

        Map<Long, List<Map<String, Object>>> byLane = new LinkedHashMap<>();
        List<Map<String, Object>> exportedLanes = new ArrayList<>();
        for (Map<String, Object> lane : lanes) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("name", lane.get("name"));
            view.put("isDone", BoardSupport.toBool(lane.get("isDone")));
            view.put("color", lane.get("color"));
            List<Map<String, Object>> bucket = new ArrayList<>();
            view.put("todos", bucket);
            exportedLanes.add(view);
            byLane.put(((Number) lane.get("id")).longValue(), bucket);
        }
        for (Map<String, Object> todo : todos) {
            Map<String, Object> view = new LinkedHashMap<>();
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
        return exportedLanes;
    }
}
