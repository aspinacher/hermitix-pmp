package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 项目 Webhook 编辑 / 删除（`PUT` / `DELETE .../webhooks/{id}`，需 `project:configure`）。
 */
public class WebhookItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("project-board.webhook.idExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "Webhook 不存在");
        }
        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("project-board.webhook.softDelete"),
                    Arrays.asList(ctx.now(), id));
            return ctx.ok(Map.of("deleted", 1));
        }
        Map<String, Object> body = ctx.request.body();
        String url = WebhookList.text(body.get("url"));
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return ctx.error(1001, "请给出合法的 http(s) URL");
        }
        ctx.db.execute(ctx.sql("project-board.webhook.update"),
                Arrays.asList(url, WebhookList.text(body.get("events")), WebhookList.text(body.get("secret")),
                        BoardSupport.toBool(body.getOrDefault("enabled", Boolean.TRUE)) ? 1 : 0, ctx.now(), id));
        return ctx.ok(Map.of("id", id));
    }
}
