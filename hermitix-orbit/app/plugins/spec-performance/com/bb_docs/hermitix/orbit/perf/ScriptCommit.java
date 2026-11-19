package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 提交脚本**工作副本**为**新版本**（`POST .../scenarios/{id}/script/commit`，需 `scenario:manage`）——S-103。
 *
 * <p>点「保存」时调：把工作副本成**一版**、并清空工作副本。无未保存改动则 `committed=false`（幂等）。</p>
 */
public class ScriptCommit implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();
        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }
        int version = ScriptDraft.commit(ctx, scenarioId,
                PerfSupport.text(ctx.request.body().get("note"), "保存"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("committed", version > 0);
        result.put("version", version);
        return ctx.ok(result);
    }
}
