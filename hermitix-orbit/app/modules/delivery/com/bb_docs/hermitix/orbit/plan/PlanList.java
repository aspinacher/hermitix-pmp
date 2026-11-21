package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 计划列表（`GET .../plans`，需 `plan:view`）：分页 + 关键词 + 状态 / 环境 / 创建人过滤。 */
public class PlanList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("plan.list.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("plan.list.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        String status = ctx.request.param("status");
        if (status != null && !status.isEmpty()) {
            where += ctx.sql("plan.list.whereStatus");
            params.add(status);
        }
        String environment = ctx.request.param("environment");
        if (environment != null && !environment.isEmpty()) {
            where += ctx.sql("plan.list.whereEnvironment");
            params.add(environment);
        }
        String creator = ctx.request.param("creator");
        if (creator != null && !creator.isEmpty()) {
            where += ctx.sql("plan.list.whereCreator");
            params.add(creator);
        }
        // 按迭代筛选（需求 29-7）：归属存扩展表 plan_iteration（EXISTS，计数查询无需改 from）
        String iterationId = ctx.request.param("iterationId");
        if (iterationId != null && !iterationId.isEmpty()) {
            where += ctx.sql("plan.list.whereIteration");
            params.add(iterationId);
        }

        // 甘特图/WBS 需要排期：left join 排期表（计划 plan_schedule / 实际 plan_actual；缺省由 PlanSupport 填）
        Map<String, Object> page = ctx.db.page(
                ctx.sql("plan.list.list") + " " + where + ctx.sql("plan.list.order"),
                ctx.sql("plan.list.count") + " " + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            PlanSupport.decorate(row);
            PlanSupport.fillSchedule(row);
        }
        return ctx.ok(page);
    }
}
