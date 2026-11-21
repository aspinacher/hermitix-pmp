package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除环境变量（`DELETE .../env/{envId}`，需 `scenario:manage`）。 */
public class EnvVarDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long envId = ctx.pathId("envId");

        int changed = ctx.db.execute(
                ctx.sql("spec-performance.env.deleteOwned"),
                Arrays.asList(envId, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "变量不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
