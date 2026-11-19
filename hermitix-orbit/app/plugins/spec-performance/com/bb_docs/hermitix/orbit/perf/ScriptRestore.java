package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 切换到某个脚本版本（`POST .../scenarios/{id}/script/versions/{vid}/restore`，需 `scenario:manage`）。
 *
 * <p><b>S-18：切换 ＝ 改「生效指针」，不落新版本</b>——版本链保持**追加式历史**，但「当前脚本」由
 * `perf_scenario_active_script` 的指针决定。此前是「回滚 ＝ 把旧内容另存为新版本」，于是**切一次多一版**
 * （且「切回」也变成「新版本」，版本列表只增不减）。</p>
 */
public class ScriptRestore implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();
        long versionId = ctx.pathId("vid");

        Map<String, Object> source = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.byIdWithVersion"),
                Arrays.asList(versionId, scenarioId, projectId, workType));
        if (source == null) {
            return ctx.error(1004, "脚本版本不存在");
        }
        // 切版本＝改「生效指针」，**不落新版本**（S-18）
        PerfSupport.setActiveScript(ctx, scenarioId, versionId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", versionId);
        result.put("version", source.get("version"));
        result.put("switched", true);
        return ctx.ok(result);
    }
}
