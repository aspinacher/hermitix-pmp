package com.bb_docs.hermitix.orbit.testcase;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除用例（`DELETE .../cases/{id}`，需 `case:manage`）——**软删除**。 */
public class CaseDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        int changed = ctx.db.execute(
                ctx.sql("testcase.caseDelete.softDelete"),
                Arrays.asList(ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "用例不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
