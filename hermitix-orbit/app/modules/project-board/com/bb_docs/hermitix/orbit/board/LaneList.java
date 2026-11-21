package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 阶段列表（`GET .../lanes`，需 `board:view`）——不含卡片。 */
public class LaneList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Map<String, Object>> lanes = ctx.db.list(
                ctx.sql("project-board.lane.list"),
                Arrays.asList(projectId, workType));
        for (Map<String, Object> lane : lanes) {
            lane.put("isDone", BoardSupport.toBool(lane.get("isDone")));
        }
        return ctx.ok(lanes);
    }
}
