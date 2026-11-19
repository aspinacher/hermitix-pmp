package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * S-88 P1：会话**消息流**（`GET .../msg/entries`，项目成员皆可读）。
 *
 * <p>按「项目 × 类型」的默认频道取最近 200 条（降序，前端按 id 升序显示）；
 * 频道不存在（从未发过）返回空列表——**GET 无副作用**。</p>
 */
public class MsgEntryList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        Map<String, Object> channel = ctx.db.one(ctx.sql("notification.msgChannel.byScope"),
                Arrays.asList(projectId, workType));
        if (channel == null || channel.get("id") == null) {
            return ctx.ok(new ArrayList<>());
        }
        long channelId = ((Number) channel.get("id")).longValue();
        return ctx.ok(ctx.db.list(ctx.sql("notification.msgEntry.listByChannel"), List.of(channelId)));
    }
}
