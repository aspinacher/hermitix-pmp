package com.bb_docs.hermitix.orbit.spec.frontend;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 更新前端用例（`PUT .../fecases/{id}`，需 `spec-frontend:manage`）。 */
public class FeCaseUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-frontend.feCaseUpdate.exists"),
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
        params.add(FeCaseSupport.joinTags(body.get("tags")));
        params.add(body.get("browser"));
        params.add(body.get("pagePath"));
        params.add(body.get("viewport"));
        params.add(ctx.now());
        params.add(id);

        ctx.db.execute(ctx.sql("spec-frontend.feCaseUpdate.update"), params);
        return ctx.ok(Map.of("id", id));
    }
}
