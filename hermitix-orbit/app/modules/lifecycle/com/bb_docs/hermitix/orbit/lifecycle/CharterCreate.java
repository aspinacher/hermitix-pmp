package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 新建立项单（`POST .../charters`）：落库即草稿，提交立项走 CharterActivate。 */
public class CharterCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Map<String, Object> body = ctx.request.body();
        String title = text(body == null ? null : body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title");
        }
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(title);
        params.add(text(body.get("customer")));
        params.add(text(body.get("contractNo")));
        params.add(text(body.get("startDate")));
        params.add(text(body.get("endDate")));
        params.add(text(body.get("goalText")));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(ctx.sql("charter.insert"), params);
        return ctx.ok(ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId)));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
