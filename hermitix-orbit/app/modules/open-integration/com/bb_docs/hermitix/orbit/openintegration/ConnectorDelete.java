package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 删除外部连接器（{@code DELETE /api/v1/open/connectors/{id}}，需 {@code open:connector:manage}）。
 */
public class ConnectorDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的连接器标识");
        }
        int changed = ctx.db.execute(ctx.sql("open.connector.delete"), Arrays.asList(id));
        if (changed == 0) {
            return ctx.error(1004, "连接器不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("deleted", true);
        return ctx.ok(result);
    }
}
