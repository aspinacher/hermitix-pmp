package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 保存环境变量（`POST .../scenarios/{id}/env`，需 `scenario:manage`）；同名覆盖。 */
public class EnvVarSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        String key = body.get("envKey") == null ? null : body.get("envKey").toString().trim();
        if (key == null || key.isEmpty()) {
            return ctx.error(1001, "变量名不能为空");
        }
        if (!key.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            return ctx.error(1001, "变量名只能由字母、数字、下划线组成，且不以数字开头");
        }

        Object value = body.get("envValue");
        int updated = ctx.db.execute(
                ctx.sql("spec-performance.env.update"),
                Arrays.asList(value, scenarioId, key));
        if (updated == 0) {
            ctx.db.insert(
                    ctx.sql("spec-performance.env.insert"),
                    Arrays.asList(scenarioId, key, value, ctx.now()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("envKey", key);
        result.put("envValue", value);
        return ctx.ok(result);
    }
}
