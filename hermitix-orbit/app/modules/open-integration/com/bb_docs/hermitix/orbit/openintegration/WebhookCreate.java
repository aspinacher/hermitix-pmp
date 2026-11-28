package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 创建 Webhook 订阅（{@code POST /api/v1/open/webhooks}，需 {@code open:webhook:manage}）。
 *
 * <p><b>唯一键是「（事件类型, URL）」</b>：同一个事件类型不得对同一个地址订阅两次——
 * 否则该事件会被投递两遍，外部系统得自己去重。故新建时先看同一 URL 下别的订阅占了哪些事件类型，
 * 有交集即拒。</p>
 *
 * <p><b>事件类型集合先规范化</b>（去重 + 字典序）再比对：{@code ["b","a"]} 与 {@code ["a","b"]}
 * 是同一件事，不规范化就会让查重漏判。</p>
 *
 * <p><b>空集合＝订阅全部事件</b>（同 notification 渠道「不选＝收全部」的口径）：
 * 空数组不是「没填」，而是「这一地址收所有事件」；它与同一 URL 下任何一条具体订阅都冲突
 * （全部 ⊇ 具体 ⇒ 那个具体事件会被投两遍）。</p>
 *
 * <p><b>secret 明文只此一次</b>：落库的是 SHA-256 哈希，库里不存明文，故之后取不回来。</p>
 */
public class WebhookCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();

        String name = OpenSupport.trimmedOrNull(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "订阅名称不能为空");
        }
        if (name.length() > 128) {
            return ctx.error(1001, "订阅名称最长 128 字符");
        }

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

        // 唯一键查重：同一 URL 下这些事件类型已被别的订阅占了
        List<String> conflicts = conflictingEventTypes(ctx, url, wanted, "");
        if (!conflicts.isEmpty()) {
            return ctx.error(1005, "该地址已订阅事件类型：" + String.join("、", conflicts));
        }

        String secret = OpenSupport.newSecret("hbs");
        String id = OpenIds.next();
        String now = ctx.now();
        // enabled 缺省＝启用（建出来就是订阅中；要建出来即停用请显式传 enabled=false）
        boolean enabled = body.containsKey("enabled") ? OpenSupport.truthy(body.get("enabled")) : true;
        ctx.db.execute(
                ctx.sql("open.webhook.insert"),
                Arrays.asList(id, name, url, eventTypes, OpenSupport.eventKey(eventTypes), OpenSupport.hashSecret(secret),
                        OpenSupport.secretPrefix(secret), enabled ? 1 : 0, now, now));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("url", url);
        result.put("events", wanted);
        // 明文只此一次
        result.put("secret", secret);
        result.put("secretPrefix", OpenSupport.secretPrefix(secret));
        result.put("maskedSecret", OpenSupport.maskedSecret(OpenSupport.secretPrefix(secret)));
        result.put("enabled", enabled);
        result.put("createTime", now);
        return ctx.ok(result);
    }

    /**
     * 同一 URL 下已被别的订阅占用的事件类型（交集）。
     *
     * <p><b>空集合（订阅全部）与任何集合都冲突</b>：全部 ⊇ 具体 ⇒ 具体事件会被投两遍。
     * 故「空集合」这一侧存在时，返回值非空即表示冲突。</p>
     *
     * @param ctx        请求上下文
     * @param url        订阅地址
     * @param wanted     本次要订阅的事件类型（空表＝订阅全部）
     * @param excludeId 要排除的订阅 id（改自己的订阅时排除自己），空串表示不排除
     * @return 冲突的事件类型（无冲突则空表）
     */
    static List<String> conflictingEventTypes(ScriptContext ctx, String url, List<String> wanted, String excludeId) {
        List<String> conflicts = new ArrayList<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("open.webhook.listEventTypesByUrl"),
                Arrays.asList(url, excludeId == null ? "" : excludeId))) {
            Object existing = row.get("events");
            List<String> existingCodes = OpenSupport.splitEventTypes(existing == null ? null : existing.toString());
            if (existingCodes.isEmpty()) {
                // 对方订阅了全部 ⇒ 与本次（无论具体还是全部）都重叠
                conflicts.add("全部事件");
                continue;
            }
            if (wanted.isEmpty()) {
                // 本次订阅全部 ⇒ 与对方已订阅的具体事件重叠
                for (String code : existingCodes) {
                    if (!conflicts.contains(code)) {
                        conflicts.add(code);
                    }
                }
                continue;
            }
            for (String code : wanted) {
                if (existingCodes.contains(code) && !conflicts.contains(code)) {
                    conflicts.add(code);
                }
            }
        }
        return conflicts;
    }
}
