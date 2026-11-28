package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 删除 Webhook 订阅（{@code DELETE /api/v1/open/webhooks/{id}}，需 {@code open:webhook:manage}）。
 *
 * <p><b>连带清掉它的投递流水</b>：表间零外键，孤儿行得自己收拾（同 notification 删渠道一并清订阅规则的口径）。
 * 投递流水是「已发生的事实」，删订阅就一并删掉，避免残留指向不存在订阅的流水。</p>
 */
public class WebhookDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的订阅标识");
        }
        int changed = ctx.db.execute(ctx.sql("open.webhook.delete"), Arrays.asList(id));
        if (changed == 0) {
            return ctx.error(1004, "订阅不存在");
        }
        // 零外键 ⇒ 删订阅一并清它的投递流水，免得留孤儿行
        ctx.db.execute(ctx.sql("open.webhookDelivery.deleteBySubscription"), Arrays.asList(id));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("deleted", true);
        return ctx.ok(result);
    }
}
