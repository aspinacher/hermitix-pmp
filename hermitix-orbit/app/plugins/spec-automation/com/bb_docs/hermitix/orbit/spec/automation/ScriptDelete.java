package com.bb_docs.hermitix.orbit.spec.automation;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 删除自动化脚本（`DELETE .../scripts/{id}`，需 `spec-automation:manage`）——软删除。 */
public class ScriptDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        int changed = ctx.db.execute(
                ctx.sql("spec-automation.scriptDelete.delete"),
                Arrays.asList(ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "记录不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
