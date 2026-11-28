package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * Webhook 投递流水（{@code GET /api/v1/open/webhooks/{id}/deliveries}，需 {@code open:webhook:view}）。
 *
 * <p>只读投影：流水由投递器写入（本模块只提供读面），故本端点不提供写入路径。
 * 订阅不存在时回 1004 而不是空列表——空列表会让人以为「没投过」，实际是「查错了对象」。</p>
 */
public class WebhookDeliveryList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的订阅标识");
        }
        Map<String, Object> subscription = ctx.db.one(ctx.sql("open.webhook.selectById"), Arrays.asList(id));
        if (subscription == null) {
            return ctx.error(1004, "订阅不存在");
        }

        int pageNum = ctx.getPageNum();
        int pageSize = ctx.getPageSize();
        Map<String, Object> page = ctx.db.page(
                ctx.sql("open.webhookDelivery.list"),
                ctx.sql("open.webhookDelivery.count"),
                Arrays.asList(id), pageNum, pageSize);
        return ctx.ok(page);
    }
}
