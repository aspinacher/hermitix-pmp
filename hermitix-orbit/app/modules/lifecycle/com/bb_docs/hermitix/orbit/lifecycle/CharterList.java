package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 立项单列表（`GET .../charters`，需 `lifecycle:charter`）：项目内全量，倒序。 */
public class CharterList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        return ctx.ok(ctx.db.list(ctx.sql("charter.list"), List.of(projectId)));
    }
}
