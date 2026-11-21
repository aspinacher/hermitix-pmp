package com.bb_docs.hermitix.orbit.testcase;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 用例详情（`GET .../cases/{id}`，需 `case:view`）。 */
public class CaseDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("testcase.caseDetail.byId"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "用例不存在");
        }
        row.put("tags", CaseSupport.tagsToList(row.get("tags")));
        return ctx.ok(row);
    }
}
