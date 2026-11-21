package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 提交立项（`POST .../charters/{id}/activate`）：状态机 草稿→已立项（仅 DRAFT 可激活）。 */
public class CharterActivate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = Long.parseLong(ctx.request.pathVar("id"));
        int updated = ctx.db.execute(ctx.sql("charter.activate"),
                List.of(ctx.now(), id, projectId));
        if (updated == 0) {
            return ctx.error(1001, "仅草稿状态可提交立项");
        }
        return ctx.ok(ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId)));
    }
}
