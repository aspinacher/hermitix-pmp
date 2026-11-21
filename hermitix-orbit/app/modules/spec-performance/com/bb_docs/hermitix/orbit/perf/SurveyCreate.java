package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 新建调研表（S-109，27 册 §5.1：POST .../surveys，需 scenario:manage）——
 * 默认「XX系统性能测试需求调研表」名 + DRAFT + MANUAL；从文档生成初稿走 parse 预览后采纳（余片）。 */
public class SurveyCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String now = ctx.now();

        Map<String, Object> body = ctx.request.body();
        String name = PerfSupport.text(body.get("name"), "XX系统性能测试需求调研表");
        String targetSystem = PerfSupport.text(body.get("targetSystem"), "");

        ctx.db.insert(ctx.sql("spec-performance.survey.insert"),
                Arrays.asList(projectId, workType, name, targetSystem, now, now));
        Map<String, Object> idRow = ctx.db.one(ctx.sql("spec-performance.survey.lastId"), Arrays.asList(projectId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("surveyId", idRow == null ? null : idRow.get("id"));
        return ctx.ok(result);
    }
}
