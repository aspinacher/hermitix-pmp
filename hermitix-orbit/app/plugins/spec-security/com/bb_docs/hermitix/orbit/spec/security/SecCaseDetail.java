package com.bb_docs.hermitix.orbit.spec.security;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 安全用例详情（`GET .../seccases/{id}`，需 `spec-security:view`）。 */
public class SecCaseDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-security.secCaseDetail.select"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "记录不存在");
        }
        row.put("tags", SecCaseSupport.tagsToList(row.get("tags")));
        return ctx.ok(row);
    }
}
