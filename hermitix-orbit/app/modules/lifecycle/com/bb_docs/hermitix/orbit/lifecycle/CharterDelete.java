package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 删除立项单（`DELETE .../charters/{id}`）：级联清里程碑（设计册 §三：删除需确认由前端承担）。 */
public class CharterDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> charter = ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId));
        if (charter == null) {
            return ctx.error(1004, "立项单不存在");
        }
        ctx.db.execute(ctx.sql("milestone.deleteAll"), List.of(id));
        ctx.db.execute(ctx.sql("charter.delete"), List.of(id, projectId));
        return ctx.ok(Map.of("deleted", true));
    }
}
