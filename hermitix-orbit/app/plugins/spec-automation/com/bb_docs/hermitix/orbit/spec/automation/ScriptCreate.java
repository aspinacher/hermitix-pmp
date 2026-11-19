package com.bb_docs.hermitix.orbit.spec.automation;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 新建自动化脚本（`POST .../scripts`，需 `spec-automation:manage`）。 */
public class ScriptCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "名称不能为空");
        }

        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(name.trim());
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(ScriptSupport.joinTags(body.get("tags")));
        params.add(body.get("framework"));
        params.add(body.get("repoPath"));
        params.add(body.get("entry"));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);

        long id = ctx.db.insert(
                ctx.sql("spec-automation.scriptCreate.insert"),
                params);
        return ctx.ok(Map.of("id", id));
    }
}
