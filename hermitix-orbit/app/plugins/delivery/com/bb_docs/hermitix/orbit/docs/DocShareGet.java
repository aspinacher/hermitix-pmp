package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 读取文档的分享 token（`GET .../docs/{id}/share`，需 `doc:view`）；没分享则 token 为 null。 */
public class DocShareGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("docs.scope.existsDoc"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "文档不存在");
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("docs.share.selectToken"), Arrays.asList(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", row == null ? null : row.get("token"));
        return ctx.ok(result);
    }
}
