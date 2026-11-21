package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * **本项目全部**场景的文件（`GET .../files`，需 `scenario:view`）。
 *
 * <p>「加载文件」「加载 JMX 脚本」两个弹窗可以切到「本项目」范围——那时列的是这个接口：
 * 项目里所有场景的文件，带**所属场景**。默认范围仍是当前场景（见 `ScenarioFiles`）。</p>
 */
public class ProjectFiles implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.scenarioFile.listProject"),
                Arrays.asList(projectId, workType)));
    }
}
