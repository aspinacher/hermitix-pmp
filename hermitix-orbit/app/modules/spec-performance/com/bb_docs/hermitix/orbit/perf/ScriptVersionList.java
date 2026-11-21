package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 脚本版本列表（`GET .../scenarios/{id}/script/versions`，需 `scenario:view`）。 */
public class ScriptVersionList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.scriptVersion.list"),
                Arrays.asList(scenarioId, projectId, workType));

        // S-18：标出**生效版本**（前端据此显示「当前」，不再一律「最大版本」）。
        // 无指针时：列表按 version desc，第 0 条即最大版本＝生效版本（老场景行为不变）。
        Map<String, Object> active = ctx.db.one(
                ctx.sql("spec-performance.activeScript.get"), Arrays.asList(scenarioId));
        long activeId = active != null && active.get("versionId") != null
                ? ((Number) active.get("versionId")).longValue()
                : (!rows.isEmpty() ? ((Number) rows.get(0).get("id")).longValue() : -1L);
        for (Map<String, Object> row : rows) {
            row.put("active", ((Number) row.get("id")).longValue() == activeId ? 1 : 0);
        }
        return ctx.ok(rows);
    }
}
