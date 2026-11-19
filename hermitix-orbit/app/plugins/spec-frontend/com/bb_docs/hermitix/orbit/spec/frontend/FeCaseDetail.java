package com.bb_docs.hermitix.orbit.spec.frontend;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 前端用例详情（`GET .../fecases/{id}`，需 `spec-frontend:view`）。 */
public class FeCaseDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-frontend.feCaseDetail.select"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "记录不存在");
        }
        row.put("tags", FeCaseSupport.tagsToList(row.get("tags")));
        return ctx.ok(row);
    }
}
