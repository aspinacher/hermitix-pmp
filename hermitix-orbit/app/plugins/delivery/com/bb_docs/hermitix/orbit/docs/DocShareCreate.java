package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

/** 生成文档分享链接（`POST .../docs/{id}/share`，需 `doc:manage`）：返回随机 token；重复调用会换新 token。 */
public class DocShareCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("docs.scope.existsDoc"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "文档不存在");
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        ctx.db.execute(ctx.sql("docs.share.deleteByDoc"), Arrays.asList(id));
        ctx.db.insert(ctx.sql("docs.share.insert"),
                Arrays.asList(token, id, ctx.now()));
        return ctx.ok(Map.of("token", token));
    }
}
