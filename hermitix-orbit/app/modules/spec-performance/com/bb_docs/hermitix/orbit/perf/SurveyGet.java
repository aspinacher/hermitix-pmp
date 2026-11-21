package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 调研表编辑页装载（S-109，27 册 §5.2：GET .../surveys/{id}，需 scenario:view）——
 * 表头 + 逐项取值（items 全量，前端按字段注册表渲染问卷形态）。 */
public class SurveyGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long surveyId = ctx.pathId();

        Map<String, Object> survey = ctx.db.one(
                ctx.sql("spec-performance.survey.get"), Arrays.asList(surveyId, projectId));
        if (survey == null) {
            return ctx.error(1004, "调研表不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("survey", survey);
        result.put("items", ctx.db.list(
                ctx.sql("spec-performance.surveyItem.list"), Arrays.asList(surveyId)));
        return ctx.ok(result);
    }
}
