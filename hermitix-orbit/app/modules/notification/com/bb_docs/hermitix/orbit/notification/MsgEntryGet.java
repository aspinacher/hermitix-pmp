package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * S-88 P1：**读单条会话消息**（`GET .../msg/entries/{id}`，项目成员皆可读）。
 */
public class MsgEntryGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        Map<String, Object> entry = ctx.db.one(ctx.sql("notification.msgEntry.byId"), List.of(id));
        if (entry == null) {
            return ctx.error(1004, "会话消息不存在");
        }
        return ctx.ok(entry);
    }
}
