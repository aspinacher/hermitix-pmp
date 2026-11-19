package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 调研表保存（S-109，27 册 §5.2：PUT .../surveys/{id}，需 scenario:manage）——
 * 表头更新 + items 整片先清后写（与高级配置同风格；编辑页持有全量项集，
 * 每项 origin/originRef/confirmed 随片回写——「每项标来源」地基）。 */
public class SurveySave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long surveyId = ctx.pathId();
        String now = ctx.now();

        Map<String, Object> body = ctx.request.body();
        String name = PerfSupport.text(body.get("name"), null);
        String targetSystem = PerfSupport.text(body.get("targetSystem"), "");
        String status = PerfSupport.text(body.get("status"), "DRAFT");
        String origin = PerfSupport.text(body.get("origin"), "MANUAL");
        Object sourceDocs = body.get("sourceDocs");

        int updated = ctx.db.execute(ctx.sql("spec-performance.survey.update"),
                Arrays.asList(name, targetSystem, status, origin, sourceDocs, now, surveyId, projectId));
        if (updated == 0) {
            return ctx.error(1004, "调研表不存在");
        }

        // items 整片先清后写
        ctx.db.execute(ctx.sql("spec-performance.surveyItem.deleteBySurvey"), Arrays.asList(surveyId));
        int saved = 0;
        for (Map<String, Object> item : PerfSupport.rows(body.get("items"))) {
            String fieldKey = PerfSupport.text(item.get("fieldKey"), null);
            if (fieldKey == null) {
                continue;
            }
            ctx.db.insert(ctx.sql("spec-performance.surveyItem.insert"),
                    Arrays.asList(surveyId, fieldKey,
                            item.get("valueText"),
                            PerfSupport.text(item.get("origin"), "MANUAL"),
                            item.get("originRef"),
                            PerfSupport.truthy(item.get("confirmed"), false) ? 1 : 0,
                            now, now));
            saved++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("saved", saved);
        result.put("status", status);
        return ctx.ok(result);
    }
}
