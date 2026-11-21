package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 缺陷可用流转（`GET .../defects/{id}/transitions`，需 `defect:view`）——前端据此渲染按钮。 */
public class DefectTransitions implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(ctx.sql("defect.common.defectStatus"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "缺陷不存在");
        }
        return ctx.ok(DefectStates.transitionsOf(row.get("status") == null ? null : row.get("status").toString()));
    }
}
