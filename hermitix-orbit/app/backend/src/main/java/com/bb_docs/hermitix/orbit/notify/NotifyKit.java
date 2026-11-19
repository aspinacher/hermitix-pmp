package com.bb_docs.hermitix.orbit.notify;

import com.bb_docs.hermitix.orbit.data.MessagePreferenceStore;
import com.bb_docs.hermitix.orbit.data.MessageStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.List;
import java.util.Map;

/**
 * 站内消息的**唯一写入方**（S-79 红线：写入方只此一处，别的域不许直接 insert）。各域发一条领域事件，
 * 由调用方把事件翻成「收件人 + 类别 + 标题 + 目标」后经此落 {@code me_message}——**两处写必分叉**。
 *
 * <p>落库前看收件人的**通知偏好**（{@code me_message_pref.inapp}）：显式关掉该类别站内消息的，不写
 * （未设偏好＝默认开）。邮件外发不在此处——由「通知渠道」插件按偏好过滤后走。</p>
 *
 * <p>插件可用（内核类对插件可见）。用法：{@code NotifyKit.send(ctx, userId, "defect.assigned", "缺陷指派给你", ...)}。</p>
 */
public final class NotifyKit {

    private NotifyKit() {
    }

    /** 发一条站内消息（不含目标，纯文本）。 */
    public static void send(ScriptContext ctx, long recipientId, String category, String title, String body) {
        send(ctx, recipientId, category, title, body, null, null, null, null);
    }

    /**
     * 发一条站内消息。
     *
     * @param recipientId 收件人（{@code sys_user.id}）
     * @param category    事件类别码（与通知目录一脉）
     * @param title       标题
     * @param body        正文（可空）
     * @param targetType  目标实体类型（如 {@code defect} / {@code execution}；可空）
     * @param targetId    目标实体 id（可空）
     * @param projectId   目标所属项目（跨工作空间跳转用；可空）
     * @param workType    目标所属工作类型（可空）
     */
    public static void send(ScriptContext ctx, long recipientId, String category, String title, String body,
                            String targetType, Object targetId, Object projectId, String workType) {
        if (recipientId <= 0) {
            return;
        }
        if (!inappEnabled(ctx, recipientId, category)) {
            return;
        }
        new MessageStore(ctx.db.database()).insert(recipientId, category, title, body, targetType,
                targetId == null ? null : String.valueOf(targetId), projectId, workType, ctx.now());
    }

    /** 收件人对该类别的站内消息是否开着（未设偏好＝默认开）。 */
    private static boolean inappEnabled(ScriptContext ctx, long recipientId, String category) {
        List<Map<String, Object>> prefs = new MessagePreferenceStore(ctx.db.database()).byUser(recipientId);
        for (Map<String, Object> pref : prefs) {
            if (category.equals(pref.get("category"))) {
                Object inapp = pref.get("inapp");
                return !(inapp instanceof Number) || ((Number) inapp).intValue() != 0;
            }
        }
        return true;
    }
}
