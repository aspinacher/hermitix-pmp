package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 删除调研表（S-109：DELETE .../surveys/{id}，需 scenario:manage）——软删。 */
public class SurveyDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long surveyId = ctx.pathId();
        String now = ctx.now();

        int updated = ctx.db.execute(ctx.sql("spec-performance.survey.delete"),
                Arrays.asList(now, surveyId, projectId));
        if (updated == 0) {
            return ctx.error(1004, "调研表不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", true);
        return ctx.ok(result);
    }
}
