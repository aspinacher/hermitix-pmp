package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Webhook 最近投递记录（`GET .../webhooks/records`，需 `project:configure`）——只列本工作空间的订阅产生的记录。
 */
public class WebhookRecords implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.webhookRecord.list"),
                Arrays.asList(projectId, workType));
        return ctx.ok(rows);
    }
}
