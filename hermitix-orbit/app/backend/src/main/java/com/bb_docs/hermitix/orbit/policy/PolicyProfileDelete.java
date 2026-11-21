package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Map;

/** 删除规范档（`DELETE /api/v1/policies/{id}`）。 */
public class PolicyProfileDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        ctx.db.execute(ctx.sql("policy.profile.delete"), java.util.List.of(id));
        return ctx.ok(Map.of("id", id));
    }
}
