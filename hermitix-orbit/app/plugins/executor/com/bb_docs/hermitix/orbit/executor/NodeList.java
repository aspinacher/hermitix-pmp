package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Map;

/**
 * 执行节点列表（`GET /api/v1/nodes`，需 `executor:view`）：返回全部节点，前端自行过滤。
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class NodeList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> nodes = ctx.db.list(ctx.sql("executor.nodeList.list"));
        return ctx.ok(nodes);
    }
}
