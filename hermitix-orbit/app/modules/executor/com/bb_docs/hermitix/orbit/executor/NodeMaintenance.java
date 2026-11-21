package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/** 节点转入维护（`POST /api/v1/nodes/{nodeId}/maintenance`，需 `executor:manage`）。 */
public class NodeMaintenance implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return NodeStatuses.set(ctx, "MAINTENANCE");
    }
}
