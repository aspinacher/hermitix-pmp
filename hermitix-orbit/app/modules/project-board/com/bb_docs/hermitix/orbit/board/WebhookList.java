package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 项目 Webhook 列表 / 新建（`GET` / `POST .../webhooks`，需 `project:configure`）。
 *
 * <p>`POST` 入参 `{url, events, secret, enabled}`——`url` 必填；`events` 逗号分隔
 * （`todo.created,todo.moved,todo.updated,todo.commented`，空 = 全部）。投递见 {@link TodoWebhookHandler}。</p>
 */
public class WebhookList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String url = text(body.get("url"));
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                return ctx.error(1001, "请给出合法的 http(s) URL");
            }
            String now = ctx.now();
            long id = ctx.db.insert(
                    ctx.sql("project-board.webhook.insert"),
                    Arrays.asList(projectId, workType, url, text(body.get("events")), text(body.get("secret")),
                            BoardSupport.toBool(body.getOrDefault("enabled", Boolean.TRUE)) ? 1 : 0, now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.webhook.list"),
                Arrays.asList(projectId, workType));
        return ctx.ok(rows);
    }

    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
