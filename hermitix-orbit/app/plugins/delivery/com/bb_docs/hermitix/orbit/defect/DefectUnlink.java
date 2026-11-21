package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 取消关联（`DELETE .../defects/{id}/links/{linkId}`，需 `defect:manage`）。 */
public class DefectUnlink implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        long linkId = ctx.pathId("linkId");
        ctx.db.execute(ctx.sql("defect.unlink.deleteLink"), Arrays.asList(linkId, id));
        return ctx.ok(Map.of("unlinked", true));
    }
}
