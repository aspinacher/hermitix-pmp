package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 通知渠道列表（`GET /api/v1/notification-channels`，需 `notification:view`）——返回数组，config 脱敏。 */
public class ChannelList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("notification.channelList.list"));
        // 订阅规则一次取全量，逐行挂上（S-78）：列表展示与编辑回显都据此，免得逐行查询
        Map<Long, Set<String>> rules = ChannelSupport.allRules(ctx);
        for (Map<String, Object> row : rows) {
            row.put("enabled", ChannelSupport.enabled(row.get("enabled")));
            row.put("config", ChannelSupport.maskConfig(row.get("config")));
            List<String> events = new ArrayList<>();
            Object id = row.get("id");
            if (id instanceof Number) {
                Set<String> subscribed = rules.get(((Number) id).longValue());
                if (subscribed != null) {
                    events.addAll(subscribed);
                }
            }
            row.put("events", events);
        }
        return ctx.ok(rows);
    }
}
