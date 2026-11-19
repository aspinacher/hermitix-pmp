package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * **项目级**看板导入（`POST .../project-board/import`，需 `board:manage:project`）——导入
 * {@link ProjectBoardExport} 产出的 JSON，按 `workType` 把每个看板落到对应工作空间。
 *
 * <p>入参 `{ mode: MERGE|REPLACE, boards:[{ workType, lanes:[...] }] }`；每个看板的语义同
 * {@link BoardImport}（MERGE 追加 / REPLACE 覆盖）。`workType` 只接受**已知工作类型**，其余条目跳过。</p>
 */
public class ProjectBoardImport implements ApiHandler {

    /** 已知工作类型（与平台 `ProjectResolver.WORK_TYPES` 对齐）——防止导入文件里塞进任意串。 */
    private static final Set<String> WORK_TYPES = Set.of(
            "functional", "performance", "automation", "security", "frontend", "chaos", "replay", "precise");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();

        Map<String, Object> body = ctx.request.body();
        List<Map<String, Object>> boards = BoardImport.rows(body.get("boards"));
        if (boards.isEmpty()) {
            return ctx.error(1001, "没有可导入的看板（boards 为空）");
        }
        String mode = body.get("mode") == null ? "MERGE" : body.get("mode").toString().trim().toUpperCase();
        boolean replace = "REPLACE".equals(mode);

        int boardCount = 0;
        int laneTotal = 0;
        int todoTotal = 0;
        for (Map<String, Object> board : boards) {
            String workType = BoardImport.text(board.get("workType"));
            if (workType == null || !WORK_TYPES.contains(workType)) {
                continue;
            }
            List<Map<String, Object>> lanes = BoardImport.rows(board.get("lanes"));
            if (lanes.isEmpty()) {
                continue;
            }
            Map<String, Object> counts = BoardImport.importBoard(ctx, projectId, workType, lanes, replace);
            boardCount++;
            laneTotal += ((Number) counts.get("lanes")).intValue();
            todoTotal += ((Number) counts.get("todos")).intValue();
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("boards", boardCount);
        result.put("lanes", laneTotal);
        result.put("todos", todoTotal);
        result.put("mode", replace ? "REPLACE" : "MERGE");
        return ctx.ok(result);
    }
}
