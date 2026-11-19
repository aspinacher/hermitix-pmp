package com.bb_docs.hermitix.orbit.report;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 报告列表（`GET .../reports`，需 `report:view`）。
 *
 * <p>数据按工作空间隔离：project_id + work_type 取自 `ctx`。Java 插件（Phase 2）的首个处理器。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class ReportList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        // 软删的报告不再显示（状态在扩展表 report_ext，守「建表只建不改」）
        String where = ctx.sql("report.list.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("report.list.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("report.list.list") + where + ctx.sql("report.list.order"),
                ctx.sql("report.list.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        return ctx.ok(page);
    }
}
