package com.bb_docs.hermitix.orbit.spec.security;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 更新安全用例（`PUT .../seccases/{id}`，需 `spec-security:manage`）。 */
public class SecCaseUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-security.secCaseUpdate.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "记录不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "名称不能为空");
        }

        List<Object> params = new ArrayList<>();
        params.add(body.get("name"));
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(SecCaseSupport.joinTags(body.get("tags")));
        params.add(body.get("riskLevel"));
        params.add(body.get("category"));
        params.add(body.get("standard"));
        params.add(ctx.now());
        params.add(id);

        ctx.db.execute(ctx.sql("spec-security.secCaseUpdate.update"), params);
        return ctx.ok(Map.of("id", id));
    }
}
