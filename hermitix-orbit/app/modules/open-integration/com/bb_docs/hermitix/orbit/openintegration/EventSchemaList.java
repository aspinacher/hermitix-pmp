package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 事件目录（{@code GET /api/v1/open/event-schemas}，需 {@code open:event-schema:view}）。
 *
 * <p><b>只读投影</b>：本端点不建表、不写入——它把「平台当前可订阅的事件类型」列出来，
 * 供订阅页选择；订阅本身落在 {@code m05_webhook_subscription}。</p>
 */
public class EventSchemaList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return ctx.ok(OpenEvents.catalog(ctx));
    }
}
