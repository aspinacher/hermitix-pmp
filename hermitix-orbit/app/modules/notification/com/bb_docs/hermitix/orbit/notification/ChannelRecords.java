package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 发送记录（`GET /api/v1/notification-channels/records`，需 `notification:view`）——分页，可选 channelId。 */
public class ChannelRecords implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("notification.channelRecords.where");
        String channelId = ctx.request.param("channelId");
        if (channelId != null && channelId.matches("\\d+")) {
            where += ctx.sql("notification.channelRecords.whereChannelId");
            params.add(Long.parseLong(channelId));
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("notification.channelRecords.list") + where + ctx.sql("notification.channelRecords.order"),
                ctx.sql("notification.channelRecords.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
