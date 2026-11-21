package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 性能场景列表（`GET .../scenarios`，需 `scenario:view`）。数据按工作空间隔离。 */
public class ScenarioList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        String where = ctx.sql("spec-performance.scenario.listWhere");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("spec-performance.scenario.listWhere.keyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        // 执行情况一并带出：执行记录总数、**进行中**的执行条数（PENDING/RUNNING）与最近一次执行状态——
        // 场景列表据此显示「哪个场景正在执行」并可跳到该场景的测试记录。
        Map<String, Object> page = ctx.db.page(
                ctx.sql("spec-performance.scenario.list") + where + ctx.sql("spec-performance.scenario.listOrder"),
                ctx.sql("spec-performance.scenario.listCount") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
