package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.MessagePreferenceStore;
import com.bb_docs.hermitix.orbit.data.MessageStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **站内消息中心**（收件侧，S-79）——本人维度（{@code /me} 前缀，登录即达，不属任何插件）。
 *
 * <ul>
 *   <li>{@code GET  /api/v1/me/messages?filter=all|unread} —— 我的消息（分页；顺带回未读数）；</li>
 *   <li>{@code POST /api/v1/me/messages/{id}/read} —— 单条已读；</li>
 *   <li>{@code POST /api/v1/me/messages/read-all} —— 全部已读；</li>
 *   <li>{@code GET/PUT /api/v1/me/message-preferences} —— 通知偏好（用户 × 类别，站内 / 邮件）；</li>
 *   <li>{@code GET  /api/v1/me/summary} —— 页头聚合（未读消息数）。</li>
 * </ul>
 *
 * <p><b>写入方唯一</b>：只有 {@link com.bb_docs.hermitix.orbit.notify.NotifyKit} 往 {@code me_message} 写；
 * 本类只读与改「已读」态。事件类别目录**一处定义**在通知插件（{@code GET /notification-events}），
 * 本类的偏好端点只存「用户覆盖」，不复制目录（避免两处定义分叉）。</p>
 */
class MessageRoutes {

    private final MessageStore messages;
    private final MessagePreferenceStore preferences;

    MessageRoutes(MessageStore messages, MessagePreferenceStore preferences) {
        this.messages = messages;
        this.preferences = preferences;
    }

    void register(Router router) {
        router.add("GET", "/api/v1/me/messages", this::list);
        router.add("POST", "/api/v1/me/messages/{id}/read", this::markRead);
        router.add("POST", "/api/v1/me/messages/read-all", this::markAllRead);
        router.add("GET", "/api/v1/me/message-preferences", this::listPreferences);
        router.add("PUT", "/api/v1/me/message-preferences", this::savePreferences);
        router.add("GET", "/api/v1/me/summary", this::summary);
    }

    /** 当前登录用户 id（{@code /me} 路由已由内核统一要求登录，此处必非空）。 */
    private static long userId(ScriptContext ctx) {
        Object id = ctx.user == null ? null : ctx.user.get("userId");
        return id instanceof Number ? ((Number) id).longValue() : 0L;
    }

    /** 我的消息列表：{@code filter=unread} 只看未读；分页返回，并带一个未读数（页头角标用）。 */
    private Object list(ScriptContext ctx) {
        long me = userId(ctx);
        boolean unreadOnly = "unread".equalsIgnoreCase(ctx.request.param("filter"));
        String where = unreadOnly ? ctx.sql("kernel.meMessage.list.unreadWhere") : "";
        List<Object> params = List.of(me);
        Map<String, Object> page = ctx.db.page(
                ctx.sql("kernel.meMessage.list.head") + where + ctx.sql("kernel.meMessage.list.tail"),
                ctx.sql("kernel.meMessage.count.head") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        page.put("unread", unreadCount(ctx, me));
        return ctx.ok(page);
    }

    /** 单条已读（幂等）：只认「本人的」消息，改不到即 404（不能标别人的）。 */
    private Object markRead(ScriptContext ctx) {
        long me = userId(ctx);
        long id = ctx.pathId();
        int changed = messages.markRead(ctx.now(), id, me);
        if (changed == 0) {
            throw ApiException.notFound("消息不存在");
        }
        return ctx.ok(Map.of("unread", unreadCount(ctx, me)));
    }

    /** 全部已读：把本人所有未读置为已读，返回受影响条数。 */
    private Object markAllRead(ScriptContext ctx) {
        long me = userId(ctx);
        int changed = messages.markAllRead(ctx.now(), me);
        return ctx.ok(Map.of("changed", changed, "unread", 0));
    }

    /** 我的通知偏好（只回**已存**的覆盖行；类别目录由通知插件端点提供，不在此复制）。 */
    private Object listPreferences(ScriptContext ctx) {
        return ctx.ok(preferences.byUser(userId(ctx)));
    }

    /**
     * 整表替换我的通知偏好。体：{@code {preferences:[{category,inapp,email}]}}；缺省／空数组＝清空
     * （回默认：站内开、邮件关）。**整表替换**（delete-then-insert）避免逐条 upsert 的方言差异。
     */
    private Object savePreferences(ScriptContext ctx) {
        long me = userId(ctx);
        Object raw = ctx.request.body().get("preferences");
        List<Map<String, Object>> prefs = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> row)) {
                    continue;
                }
                Object category = ((Map<?, ?>) row).get("category");
                if (category == null || category.toString().isBlank()) {
                    continue;
                }
                prefs.add(Map.of(
                        "category", category.toString(),
                        "inapp", flag(((Map<?, ?>) row).get("inapp")),
                        "email", flag(((Map<?, ?>) row).get("email"))));
            }
        } else if (raw != null) {
            throw ApiException.invalid("preferences 必须是数组");
        }
        preferences.deleteByUser(me);
        for (Map<String, Object> pref : prefs) {
            preferences.insert(me, String.valueOf(pref.get("category")),
                    ((Number) pref.get("inapp")).intValue(), ((Number) pref.get("email")).intValue());
        }
        return ctx.ok(preferences.byUser(me));
    }

    /** 页头聚合：未读消息数。（我的待办 / 进行中执行由各插件 `/me/*` 端点提供，见 07 §六B。） */
    private Object summary(ScriptContext ctx) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("unreadMessages", unreadCount(ctx, userId(ctx)));
        return ctx.ok(data);
    }

    private long unreadCount(ScriptContext ctx, long me) {
        return messages.unreadCount(me);
    }

    /** 布尔或数字都收；缺省＝真（站内默认开）。 */
    private static int flag(Object value) {
        if (value == null) {
            return 1;
        }
        if (value instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0 ? 1 : 0;
        }
        return Boolean.parseBoolean(value.toString()) ? 1 : 0;
    }
}
