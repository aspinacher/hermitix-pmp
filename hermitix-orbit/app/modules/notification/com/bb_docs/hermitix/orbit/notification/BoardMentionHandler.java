package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.notify.NotifyKit;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 待办评论里的 **@提及** → 两个出口：**站内**（`me_message`，经 {@link NotifyKit}，S-206 第三批）与
 * **外发渠道**（S-206 第四批）。
 *
 * <p>卡片插件在评论落库后广播该事件（载荷带 `mentions` 名单 / 卡片 key 与标题 / 项目与类型），**只在真抽到 @
 * 时才广播**。本处理器把类别归出（{@link NotifyEvents}：`board.mention` → `board.mentioned`）后分发给两个出口：
 * 外发走 {@link ChannelSupport#deliverChannels}，**与收件人无关**；站内给**每一个**被 @ 到的人经
 * {@link NotifyKit} 落一条消息——写入方唯一（S-79 红线）。</p>
 *
 * <p>站内不发的情形：名单里认不出的用户名（对不上 `sys_user`）、作者 **@ 到自己**。卡片本身的其它变化
 * （新建 / 流转 / 评论）另走 `board.todo.changed`。</p>
 */
public class BoardMentionHandler implements EventHandler {

    @Override
    public void handle(ScriptContext ctx) {
        Map<String, Object> payload = ctx.payload == null ? Map.of() : ctx.payload;
        String category = NotifyEvents.categoryOf(ctx.event, payload);
        if (!"board.mentioned".equals(category)) {
            return;
        }
        String message = compose(payload);
        // 外发先于名单判定：渠道订阅的是**事件类别**，认不出被 @ 的人也不影响渠道投递
        ChannelSupport.deliverChannels(ctx, category, message, payload);
        Object raw = payload.get("mentions");
        if (!(raw instanceof Collection)) {
            return;
        }
        String author = payload.get("from") == null ? null : payload.get("from").toString();
        for (Object item : (Collection<?>) raw) {
            String username = item == null ? null : item.toString();
            if (username == null || username.isEmpty() || username.equals(author)) {
                continue; // 作者 @ 到自己：不发
            }
            long recipientId = userIdOf(ctx, username);
            if (recipientId <= 0) {
                continue; // 认不出的人（用户名对不上用户表）：不发
            }
            NotifyKit.send(ctx, recipientId, category, "有人在待办里 @ 了你", message, "todo",
                    payload.get("todoId"), payload.get("projectId"),
                    payload.get("workType") == null ? null : payload.get("workType").toString());
        }
    }

    /** 提及名单里的用户名 → 用户 id（空 / 认不出＝0）。 */
    private static long userIdOf(ScriptContext ctx, String username) {
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.UserStore(ctx.db.database()).idByUsername(username);
        Object id = row == null ? null : row.get("id");
        return id instanceof Number ? ((Number) id).longValue() : 0L;
    }

    /** 成文：`[待办] alice 在「pay-31」里 @ 了你：修登录偶发失败`。 */
    static String compose(Map<String, Object> payload) {
        String author = str(payload.get("from"));
        String key = str(payload.get("key"));
        String title = str(payload.get("title"));
        StringBuilder sb = new StringBuilder("[待办] ");
        sb.append(author == null ? "有人" : author).append(" 在");
        sb.append(key == null ? "卡片" : "「" + key + "」").append("里 @ 了你");
        if (title != null) {
            sb.append('：').append(title);
        }
        return sb.toString();
    }

    private static String str(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }
}
