package com.bb_docs.hermitix.orbit.report;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 报告详情（`GET .../reports/{id}`，需 `report:view`）。
 *
 * <p>逐条结果来自 report_case_result，按 report_id 关联后拼进 `caseResults`。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class ReportDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> report = ctx.db.one(
                ctx.sql("report.detail.select"),
                Arrays.asList(id, projectId, workType));
        if (report == null) {
            return ctx.error(1004, "报告不存在");
        }

        report.put("caseResults", ctx.db.list(
                ctx.sql("report.detail.caseResults"),
                Arrays.asList(id)));

        return ctx.ok(report);
    }
}
