package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除一条线索（`DELETE .../diag-cases/{id}/clues/{clueId}`，`diag:manage`）。 */
public class DiagClueItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long caseId = ctx.pathId();
        long clueId = ctx.pathId("clueId");
        if (!DiagSupport.caseExists(ctx, caseId)) {
            return ctx.error(1004, "分析案不存在");
        }
        int removed = ctx.db.execute(ctx.sql("diagnosis.clueItem.delete"),
                Arrays.asList(clueId, caseId));
        return ctx.ok(Map.of("deleted", removed));
    }
}
