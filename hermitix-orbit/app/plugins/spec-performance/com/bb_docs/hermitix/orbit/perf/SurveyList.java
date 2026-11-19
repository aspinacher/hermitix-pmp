package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 调研表列表（S-109，27 册 §5.1：GET .../surveys，需 scenario:view）。 */
public class SurveyList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("surveys", ctx.db.list(
                ctx.sql("spec-performance.survey.list"), Arrays.asList(projectId)));
        return ctx.ok(result);
    }
}
