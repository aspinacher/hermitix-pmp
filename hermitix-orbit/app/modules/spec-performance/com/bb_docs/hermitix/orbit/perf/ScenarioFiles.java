package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/** 场景文件列表（`GET .../scenarios/{id}/files`，需 `scenario:view`）。 */
public class ScenarioFiles implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        // active：该文件是否为**当前脚本的来源**（按文件名与最新脚本版本比对）——场景列表与
        // 「选择 JMX 脚本」弹窗据此显示"当前脚本"。
        // 用文件名而不是存储路径：解析时会**自动格式化监听器**并另存一版脚本，那份副本有自己的
        // 存储路径，而"来源文件"还是这个上传的 .jmx。
        // enabled：该文件是否**参与本次压测**（文件对话框里勾选的结果，缺省视为启用）
        return ctx.ok(ctx.db.list(
                ctx.sql("spec-performance.scenarioFile.list"),
                Arrays.asList(scenarioId, projectId, workType)));
    }
}
