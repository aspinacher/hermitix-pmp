package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 立项单详情（`GET .../charters/{id}`）：单头 + 里程碑时间轴。 */
public class CharterDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> charter = ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId));
        if (charter == null) {
            return ctx.error(1004, "立项单不存在");
        }
        charter.put("milestones", ctx.db.list(ctx.sql("milestone.list"), List.of(id)));
        return ctx.ok(charter);
    }
}
