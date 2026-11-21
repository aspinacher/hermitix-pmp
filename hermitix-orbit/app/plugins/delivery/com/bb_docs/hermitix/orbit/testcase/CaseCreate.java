package com.bb_docs.hermitix.orbit.testcase;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 新建用例（`POST .../cases`，需 `case:manage`）。 */
public class CaseCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "用例名称不能为空");
        }

        Object caseType = body.get("caseType");
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(name.trim());
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(CaseSupport.joinTags(body.get("tags")));
        params.add(caseType == null || caseType.toString().isEmpty() ? "API_TEST" : caseType);
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);

        long id = ctx.db.insert(
                ctx.sql("testcase.caseCreate.insert"),
                params);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("version", 1);
        return ctx.ok(result);
    }
}
