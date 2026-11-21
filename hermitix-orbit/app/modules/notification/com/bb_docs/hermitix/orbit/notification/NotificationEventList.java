package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 通知**事件类别目录**（`GET /api/v1/notification-events`，需 `notification:view`）。
 *
 * <p>渠道按类别订阅（S-78）时的选项来源——目录一处定义在 {@link NotifyEvents}，可经
 * {@code sys_config: notification.events} 外置覆盖。返回裸数组 {@code [{code,label}]}。</p>
 */
public class NotificationEventList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return ctx.ok(NotifyEvents.catalog(ctx));
    }
}
