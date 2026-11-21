package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 看板事件 → **项目 Webhook 投递**（H-15）：订阅 `board.todo.changed`（看板写入侧广播），
 * 对每个**已启用且事件匹配**的 Webhook POST JSON，并落一条投递记录（`pm_webhook_record`）。
 *
 * <p>与通知插件同一套路：只认事件名与载荷，不跨插件读表。`events` 为空 = 订阅全部事件。</p>
 */
public class TodoWebhookHandler implements EventHandler {

    private static final String EVENT = "board.todo.changed";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public void handle(ScriptContext ctx) {
        if (!EVENT.equals(ctx.event)) {
            return;
        }
        Map<String, Object> payload = ctx.payload == null ? Map.of() : ctx.payload;
        Long projectId = BoardSupport.toLongOrNull(payload.get("projectId"));
        String workType = payload.get("workType") == null ? null : payload.get("workType").toString();
        String eventType = payload.get("event") == null ? null : payload.get("event").toString();
        if (projectId == null || workType == null || eventType == null) {
            return;
        }
        List<Map<String, Object>> hooks = ctx.db.list(
                ctx.sql("project-board.webhook.listEnabled"),
                Arrays.asList(projectId, workType));
        String body = JSON.writeValueAsString(payload);
        for (Map<String, Object> hook : hooks) {
            if (!matches(hook.get("events"), eventType)) {
                continue;
            }
            String url = hook.get("url") == null ? null : hook.get("url").toString();
            if (url == null || url.isEmpty()) {
                continue;
            }
            String secret = hook.get("secret") == null ? null : hook.get("secret").toString();
            String status = WebhookSender.post(url, secret, body);
            ctx.db.insert(ctx.sql("project-board.webhookRecord.insert"),
                    Arrays.asList(((Number) hook.get("id")).longValue(), eventType,
                            status.startsWith("SUCCESS") ? "SUCCESS" : "FAILED", status, ctx.now()));
        }
    }

    /** `events`（逗号分隔）为空 → 全部事件；否则要求包含该事件名。 */
    private static boolean matches(Object events, String eventType) {
        if (events == null || events.toString().trim().isEmpty()) {
            return true;
        }
        for (String item : events.toString().split(",")) {
            if (item.trim().equals(eventType)) {
                return true;
            }
        }
        return false;
    }
}
