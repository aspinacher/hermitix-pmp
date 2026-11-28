package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 更新 Webhook 订阅（{@code PUT /api/v1/open/webhooks/{id}}，需 {@code open:webhook:manage}）。
 *
 * <p><b>只更新请求体里出现的字段</b>：没带的字段保持原样。这样「只想停用」不必把事件集合与地址再发一遍，
 * 而改地址/改事件集合时才需要重过唯一键与格式校验。</p>
 *
 * <p><b>secret 不可改</b>：改订阅不该悄悄换掉签名密钥（外部系统已经按旧密钥配好了）；
 * 要换密钥应当删掉重建。</p>
 */
public class WebhookUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的订阅标识");
        }
        Map<String, Object> existing = ctx.db.one(ctx.sql("open.webhook.selectById"), Arrays.asList(id));
        if (existing == null) {
            return ctx.error(1004, "订阅不存在");
        }

        Map<String, Object> body = ctx.request.body();
        List<String> sets = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (body.containsKey("name")) {
            String name = OpenSupport.trimmedOrNull(body.get("name"));
            if (name == null) {
                return ctx.error(1001, "订阅名称不能为空");
            }
            if (name.length() > 128) {
                return ctx.error(1001, "订阅名称最长 128 字符");
            }
            sets.add(ctx.sql("open.webhook.setName"));
            params.add(name);
        }
        if (body.containsKey("url")) {
            String url = OpenSupport.trimmedOrNull(body.get("url"));
            if (url == null) {
                return ctx.error(1001, "订阅地址不能为空");
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return ctx.error(1001, "订阅地址必须以 http:// 或 https:// 开头");
            }
            if (url.length() > 512) {
                return ctx.error(1001, "订阅地址最长 512 字符");
            }
            sets.add(ctx.sql("open.webhook.setUrl"));
            params.add(url);
        }
        if (body.containsKey("events")) {
            Object rawEvents = body.get("events");
            if (!(rawEvents instanceof List<?>)) {
                return ctx.error(1001, "events 必须是事件类型码数组");
            }
            String eventTypes = OpenSupport.normalizeEventTypes(rawEvents);
            List<String> wanted = OpenSupport.splitEventTypes(eventTypes);
            for (String code : wanted) {
                if (!OpenSupport.validEventCode(code)) {
                    return ctx.error(1001, "事件类型码形态不合法：" + code + "（应为 <模块>.<对象>.<动作>）");
                }
            }
            // 唯一键查重：同一 URL 下这些事件类型已被**别的**订阅占了（排除自己）
            List<String> conflicts = WebhookCreate.conflictingEventTypes(ctx, urlOf(existing, body),
                    wanted, id);
            if (!conflicts.isEmpty()) {
                return ctx.error(1005, "该地址已订阅事件类型：" + String.join("、", conflicts));
            }
            sets.add(ctx.sql("open.webhook.setEventTypes"));
            params.add(eventTypes);
            params.add(OpenSupport.eventKey(eventTypes));
        }
        if (body.containsKey("enabled")) {
            sets.add(ctx.sql("open.webhook.setEnabled"));
            params.add(OpenSupport.truthy(body.get("enabled")) ? 1 : 0);
        }
        if (sets.isEmpty()) {
            return ctx.error(1001, "没有可更新的字段（name / url / events / enabled）");
        }

        sets.add(ctx.sql("open.webhook.setUpdateTime"));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("open.webhook.updateHead") + String.join(", ", sets)
                + ctx.sql("open.webhook.updateTail"), params);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", body.containsKey("name") ? body.get("name") : existing.get("name"));
        result.put("url", body.containsKey("url") ? body.get("url") : existing.get("url"));
        result.put("events", body.containsKey("events")
                ? OpenSupport.splitEventTypes(OpenSupport.normalizeEventTypes(body.get("events")))
                : OpenSupport.splitEventTypes(existing.get("events") == null ? "" : existing.get("events").toString()));
        result.put("enabled", body.containsKey("enabled")
                ? OpenSupport.truthy(body.get("enabled"))
                : OpenSupport.truthy(existing.get("enabled")));
        return ctx.ok(result);
    }

    /**
     * 改事件集合时的目标 URL：请求体带了 url 就用新的，否则沿用库里的——
     * 唯一键是「（事件集合, URL）」的组合，只改一边也要按组合判重。
     */
    private static String urlOf(Map<String, Object> existing, Map<String, Object> body) {
        String url = OpenSupport.trimmedOrNull(body.get("url"));
        if (url != null) {
            return url;
        }
        Object stored = existing.get("url");
        return stored == null ? "" : stored.toString();
    }
}
