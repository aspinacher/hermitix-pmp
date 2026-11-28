package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Map;

/**
 * Webhook 订阅列表（{@code GET /api/v1/open/webhooks}，需 {@code open:webhook:manage}）。
 *
 * <p>回显事件类型集合（拆成数组给前端直接用）与 secret 的遮罩值；secret 本体永不出现在列表里。</p>
 *
 * <p><b>回裸数组且取全量</b>（同 notification 渠道列表口径）：页面在客户端做本地检索与分页
 * （DataTable 的 {@code localFields}），故服务端若只回一页，页面的「搜索」就只搜得到那一页。</p>
 */
public class WebhookList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("open.webhook.list"));
        for (Map<String, Object> row : rows) {
            Object events = row.get("events");
            row.put("events", OpenSupport.splitEventTypes(events == null ? null : events.toString()));
            Object prefix = row.get("secretPrefix");
            row.put("maskedSecret", OpenSupport.maskedSecret(prefix == null ? null : prefix.toString()));
            // 库里是 tinyint 0/1，对外统一给布尔（页面直接拿它渲染开关）
            row.put("enabled", OpenSupport.truthy(row.get("enabled")));
        }
        return ctx.ok(rows);
    }
}
