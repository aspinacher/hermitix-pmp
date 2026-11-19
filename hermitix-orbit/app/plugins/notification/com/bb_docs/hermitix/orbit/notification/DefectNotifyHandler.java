package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.notify.NotifyKit;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;

import java.util.Map;

/**
 * 缺陷变化 → 两个出口：**站内**（`me_message`，经 {@link NotifyKit}）与**外发渠道**（邮件 / Webhook，落
 * {@code notification_record}）。
 *
 * <p>订阅 `defect.changed`（缺陷插件广播），一处归出**事件类别**（{@link NotifyEvents}）后分发给两个出口——
 * 类别同源，站内偏好与渠道订阅不会各表一套。站内只对「有明确收件人」的类别投递（缺陷指派 → 被指派人）；
 * 外发一律走 {@link ChannelSupport#deliverChannels}（与性能 / 卡片插件共用同一处投递口径）。</p>
 *
 * <p>只落记录 / 只发消息、不读缺陷插件的表：载荷里已带标题 / 状态流转 / 处理人 id，足够成文。</p>
 */
public class DefectNotifyHandler implements EventHandler {

    @Override
    public void handle(ScriptContext ctx) {
        Map<String, Object> payload = ctx.payload == null ? Map.of() : ctx.payload;
        // 本次投递的事件类别（S-78）：缺陷新建 / 流转 / 指派——站内偏好与渠道订阅都按它挑
        String category = NotifyEvents.categoryOf(ctx.event, payload);
        String message = compose(payload);
        deliverInApp(ctx, category, message, payload);
        ChannelSupport.deliverChannels(ctx, category, message, payload);
    }

    /**
     * 站内投递（S-79 的唯一写入方 `NotifyKit`）：只对**有明确收件人**的类别投递。
     *
     * <p>当前唯一一例＝缺陷指派 → 被指派人（载荷 `assigneeId`）。自己指派给自己不发（`actorId` 判定）；
     * 收件人关掉了该类别的站内消息也不发（由 `NotifyKit` 按偏好过滤）。</p>
     */
    private static void deliverInApp(ScriptContext ctx, String category, String message,
                                     Map<String, Object> payload) {
        if (!"defect.assigned".equals(category)) {
            return;
        }
        Object recipient = payload.get("assigneeId");
        if (!(recipient instanceof Number)) {
            return;
        }
        long recipientId = ((Number) recipient).longValue();
        Object actor = payload.get("actorId");
        long actorId = actor instanceof Number ? ((Number) actor).longValue() : 0L;
        if (recipientId <= 0 || recipientId == actorId) {
            return;
        }
        NotifyKit.send(ctx, recipientId, category, "缺陷指派给你", message, "defect",
                payload.get("defectId"), payload.get("projectId"),
                payload.get("workType") == null ? null : payload.get("workType").toString());
    }

    /** 成文：`[缺陷] 新建 · NEW #12 标题（处理人 x）` · `[缺陷] NEW -> FIXED #12 ...` · `[缺陷] 指派给 bob #12 ...`。 */
    static String compose(Map<String, Object> payload) {
        String eventType = str(payload.get("eventType"));
        String title = str(payload.get("title"));
        String from = str(payload.get("fromStatus"));
        String to = str(payload.get("status"));
        String assignee = str(payload.get("assignee"));
        StringBuilder sb = new StringBuilder("[缺陷] ");
        if ("TRANSITIONED".equals(eventType)) {
            sb.append(from).append(" -> ").append(to);
        } else if ("ASSIGNED".equals(eventType)) {
            sb.append("指派给 ").append(assignee == null ? "某人" : assignee);
        } else {
            sb.append("新建 · ").append(to);
        }
        sb.append(" #").append(payload.get("defectId"));
        if (title != null) {
            sb.append(' ').append(title);
        }
        if (assignee != null && !"ASSIGNED".equals(eventType)) {
            sb.append("（处理人 ").append(assignee).append('）');
        }
        return sb.toString();
    }

    private static String str(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }
}
