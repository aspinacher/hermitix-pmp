package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 发送测试消息（`POST .../{id}/test`，需 `notification:manage`）。
 *
 * <p>**真实投递**（H-9）：Webhook 会真的 POST 出去（带签名 / 重试，见 {@link Notifier}），
 * 按结果落 `notification_record`（SUCCESS / FAILED）。EMAIL 尚未接入，落 PENDING。</p>
 */
public class ChannelTest implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> channel = ctx.db.one(
                ctx.sql("notification.channelTest.select"), Arrays.asList(id));
        if (channel == null) {
            return ctx.error(1004, "渠道不存在");
        }

        String message = "测试消息：" + channel.get("name");
        Notifier.Result result = Notifier.send(
                ctx, id, String.valueOf(channel.get("type")), text(channel.get("config")), message);
        String detail = result.detail() == null ? "" : result.detail();
        long recordId = ctx.db.insert(
                ctx.sql("notification.record.insert"),
                Arrays.asList(id, result.status(), message + "｜" + detail, ctx.now()));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("recordId", recordId);
        response.put("status", result.status());
        response.put("detail", detail);
        return ctx.ok(response);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
