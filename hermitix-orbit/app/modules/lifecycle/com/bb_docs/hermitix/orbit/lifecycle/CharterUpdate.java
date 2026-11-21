package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 修改立项单（`PUT .../charters/{id}`）：基本信息覆盖；状态机走 CharterActivate。 */
public class CharterUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> body = ctx.request.body();
        String title = text(body == null ? null : body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title");
        }
        List<Object> params = new ArrayList<>();
        params.add(title);
        params.add(text(body.get("customer")));
        params.add(text(body.get("contractNo")));
        params.add(text(body.get("startDate")));
        params.add(text(body.get("endDate")));
        params.add(text(body.get("goalText")));
        params.add(ctx.now());
        params.add(id);
        params.add(projectId);
        ctx.db.execute(ctx.sql("charter.update"), params);
        return ctx.ok(ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId)));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
