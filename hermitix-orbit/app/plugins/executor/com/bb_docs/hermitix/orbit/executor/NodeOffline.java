package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/** 节点下线（`POST /api/v1/nodes/{nodeId}/offline`，需 `executor:manage`）。 */
public class NodeOffline implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return NodeStatuses.set(ctx, "OFFLINE");
    }
}
