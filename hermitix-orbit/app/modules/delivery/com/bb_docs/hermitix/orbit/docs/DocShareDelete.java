package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 取消文档分享（`DELETE .../docs/{id}/share`，需 `doc:manage`）：删掉 token，旧链接即刻失效。 */
public class DocShareDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("docs.scope.existsDoc"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "文档不存在");
        }
        ctx.db.execute(ctx.sql("docs.share.deleteByDoc"), Arrays.asList(id));
        return ctx.ok(Map.of("revoked", true));
    }
}
