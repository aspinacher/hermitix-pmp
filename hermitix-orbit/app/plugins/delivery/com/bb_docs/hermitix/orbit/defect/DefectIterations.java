package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 当前项目的**迭代列表**（`GET .../iterations`，需 `defect:view`）——给缺陷页的「迭代」筛选与归属用。
 * 读内核表 `sys_project_iteration`（内核拥有、插件只读）。
 */
public class DefectIterations implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        return ctx.ok(ctx.db.list(
                ctx.sql("defect.iterations.list"),
                Arrays.asList(projectId)));
    }
}
