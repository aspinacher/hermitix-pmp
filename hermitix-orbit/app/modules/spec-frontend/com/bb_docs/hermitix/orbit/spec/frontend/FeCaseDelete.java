package com.bb_docs.hermitix.orbit.spec.frontend;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 删除前端用例（`DELETE .../fecases/{id}`，需 `spec-frontend:manage`）——软删除。 */
public class FeCaseDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        int changed = ctx.db.execute(
                ctx.sql("spec-frontend.feCaseDelete.delete"),
                Arrays.asList(ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "记录不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
