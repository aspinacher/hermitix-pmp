package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 把若干次执行**归入某项目迭代**（`POST .../executions/iteration`，需 `scenario:manage`）。
 *
 * <p>请求体 `{executionIds: [1,2], iterationId: 3}`——批量；`iterationId` 为空表示**清除归属**。
 * 归属存扩展表 `perf_execution_iteration`（守「建表只建不改」）；迭代是内核表 `sys_project_iteration`。
 * 「按迭代看测试记录」由列表带出的 `iterationId/iterationName` 支撑。</p>
 */
public class ExecutionIteration implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        Long iterationId = PerfSupport.asLong(body.get("iterationId"));
        if (iterationId != null && ctx.db.one(
                ctx.sql("spec-performance.iteration.idExists"),
                Arrays.asList(iterationId, projectId)) == null) {
            return ctx.error(1004, "迭代不存在");
        }

        List<Long> ids = new ArrayList<>();
        Object raw = body.get("executionIds");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                Long id = PerfSupport.asLong(item);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要设置的执行记录（executionIds）");
        }

        String now = ctx.now();
        int updated = 0;
        for (Long executionId : ids) {
            if (ctx.db.one(ctx.sql("spec-performance.execution.idExists"),
                    Arrays.asList(executionId, projectId, workType)) == null) {
                continue;   // 不属于本工作空间：忽略
            }
            if (iterationId == null) {
                ctx.db.execute(ctx.sql("spec-performance.executionIteration.delete"),
                        Arrays.asList(executionId));
            } else {
                int changed = ctx.db.execute(
                        ctx.sql("spec-performance.executionIteration.update"),
                        Arrays.asList(iterationId, now, executionId));
                if (changed == 0) {
                    ctx.db.insert(ctx.sql("spec-performance.executionIteration.insert"),
                            Arrays.asList(executionId, iterationId, now));
                }
            }
            updated++;
        }
        return ctx.ok(Map.of("updated", updated));
    }
}
