package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **项目级**看板导出（`GET .../project-board/export`，需 `board:view:project`）——把**整个项目**所有工作类型
 * 的看板导成一个可移植 JSON（无内部 id）。
 *
 * <p>结构：`{ format:"hermitix-orbit.project-board", version, exportedAt, projectName,
 * boards:[{ workType, lanes:[{name,isDone,color,todos:[...]}] }] }`——只含**有数据**的工作类型。
 * 导入见 {@link ProjectBoardImport}（同格式）。单工作空间的导出见 {@link BoardExport}。</p>
 */
public class ProjectBoardExport implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();

        List<Map<String, Object>> typeRows = ctx.db.list(
                ctx.sql("project-board.lane.workTypes"),
                Arrays.asList(projectId));
        List<Map<String, Object>> boards = new ArrayList<>();
        for (Map<String, Object> row : typeRows) {
            String workType = row.get("workType") == null ? null : row.get("workType").toString();
            if (workType == null || workType.isEmpty()) {
                continue;
            }
            List<Map<String, Object>> lanes = BoardExport.exportLanes(ctx, projectId, workType);
            if (lanes.isEmpty()) {
                continue;
            }
            Map<String, Object> board = new LinkedHashMap<>();
            board.put("workType", workType);
            board.put("lanes", lanes);
            boards.add(board);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("format", "hermitix-orbit.project-board");
        result.put("version", 1);
        result.put("exportedAt", ctx.now());
        result.put("projectName", ctx.project == null ? null : ctx.project.get("name"));
        result.put("boards", boards);
        return ctx.ok(result);
    }
}
