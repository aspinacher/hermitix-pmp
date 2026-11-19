package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 通知渠道详情（`GET .../{id}`，需 `notification:view`）——config 脱敏后返回。 */
public class ChannelDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(
                ctx.sql("notification.channelDetail.select"),
                Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "渠道不存在");
        }
        row.put("enabled", ChannelSupport.enabled(row.get("enabled")));
        row.put("config", ChannelSupport.maskConfig(row.get("config")));
        // 事件类别订阅（S-78）：空数组＝未设规则＝收全部
        row.put("events", ChannelSupport.rulesOf(ctx, id));
        return ctx.ok(row);
    }
}
