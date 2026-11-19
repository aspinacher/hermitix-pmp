package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * S-88 P1：**建会话频道**（`POST .../msg/channels`，需 `msg:create`）——topic 可自定义；
 * 默认频道（topic 空）由发送侧隐式建，这里承载 22 册「建」端点（自定义主题的会话）。
 */
public class MsgChannelCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        Map<String, Object> body = ctx.request.body();
        String topic = body.get("topic") == null || body.get("topic").toString().isBlank()
                ? null : body.get("topic").toString().trim();
        String author = ctx.user == null ? null : ctx.user.get("username") == null
                ? null : ctx.user.get("username").toString();
        long id = ctx.db.insert(ctx.sql("notification.msgChannel.insert"),
                Arrays.asList(projectId, workType, topic, author, ctx.now()));
        return ctx.ok(java.util.Map.of("id", id, "topic", topic == null ? "" : topic));
    }
}
