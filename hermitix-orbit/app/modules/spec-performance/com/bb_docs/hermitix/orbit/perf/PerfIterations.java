package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 当前项目的**迭代列表**（`GET .../iterations`，需 `scenario:view`）——给测试记录页的「迭代」筛选与归属用。
 *
 * <p>读内核表 `sys_project_iteration`（内核拥有、插件只读），不重复维护。</p>
 */
public class PerfIterations implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.iteration.list"),
                Arrays.asList(projectId)));
    }
}
