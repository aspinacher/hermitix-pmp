package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 缺陷统计（`GET .../defects/statistics`，需 `defect:view`）——只覆盖当前工作空间。 */
public class DefectStatistics implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        List<Object> scope = Arrays.asList(projectId, workType);

        long total = ctx.db.count(
                ctx.sql("defect.statistics.count"), scope);
        List<Map<String, Object>> byStatus = ctx.db.list(
                ctx.sql("defect.statistics.byStatus"), scope);
        List<Map<String, Object>> bySeverity = ctx.db.list(
                ctx.sql("defect.statistics.bySeverity"), scope);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("byStatus", byStatus);
        result.put("bySeverity", bySeverity);
        return ctx.ok(result);
    }
}
