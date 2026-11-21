package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/** 节点上线（`POST /api/v1/nodes/{nodeId}/online`，需 `executor:manage`）。 */
public class NodeOnline implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return NodeStatuses.set(ctx, "ONLINE");
    }
}
