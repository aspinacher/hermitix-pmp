package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除场景（`DELETE .../scenarios/{id}`，需 `scenario:manage`）——软删除。 */
public class ScenarioDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        // S-149：软删时**把 name 改写成 `原名#deleted#<id>`**——唯一键（项目 × 类型 × 名）才不挡「同名重建」
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.scenario.name"), Arrays.asList(id));
        String oldName = row == null || row.get("name") == null ? "" : row.get("name").toString();
        String tombstoned = oldName + "#deleted#" + id;

        int changed = ctx.db.execute(
                ctx.sql("spec-performance.scenario.softDelete"),
                Arrays.asList(tombstoned, ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "记录不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
