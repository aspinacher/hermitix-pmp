package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 压测执行列表（**工作空间级**，`GET .../executions`，需 `scenario:view`）——带场景名与实时进度。 */
public class ExecutionsAll implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        // 迭代归属（需求 29-7）：归入某项目迭代后带出迭代名，便于「按迭代看」
        // 执行机领取后的实时进度（没被领取/没上报为 null；前端给 RUNNING 行画进度）
        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.execution.list"),
                Arrays.asList(projectId, workType)));
    }
}
