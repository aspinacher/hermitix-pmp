package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除通知渠道（`DELETE .../{id}`，需 `notification:manage`）。 */
public class ChannelDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        int changed = ctx.db.execute(ctx.sql("notification.channelDelete.delete"), Arrays.asList(id));
        if (changed == 0) {
            return ctx.error(1004, "渠道不存在");
        }
        // 表间无外键：删渠道一并清其订阅规则（S-78），免得留孤儿行
        ctx.db.execute(ctx.sql("notification.rule.deleteByChannel"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }
}
