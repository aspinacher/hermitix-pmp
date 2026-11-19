package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 重命名场景里的一个脚本文件（`POST .../scenarios/{id}/files/{fileId}/rename`，需 `scenario:manage`）。
 *
 * <p>「当前脚本」是**按文件名匹配**的（{@link ScenarioFiles} 里 `perf_scenario_file.filename` 等于
 * 最新脚本版本的 `filename`）——所以光改文件名会把 active 标记弄丢。这里**连最新版本的文件名一起改**
 * （只改最新那版；历史版本保持原样，不篡改历史）。</p>
 */
public class ScenarioFileRename implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();
        long fileId = ctx.pathId("fileId");

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Map<String, Object> file = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.idNameInScenario"),
                Arrays.asList(fileId, scenarioId, projectId, workType));
        if (file == null) {
            return ctx.error(1004, "文件不存在");
        }

        String filename = PerfSupport.text(ctx.request.body().get("filename"), null);
        if (filename == null) {
            return ctx.error(1001, "请给出新的文件名");
        }
        filename = filename.trim();
        if (filename.isEmpty()) {
            return ctx.error(1001, "文件名不能为空");
        }
        String oldName = file.get("filename").toString();
        if (filename.equals(oldName)) {
            return ctx.ok(Map.of("id", fileId, "filename", filename));
        }
        if (ctx.db.one(ctx.sql("spec-performance.scenarioFile.idByNameExcl"),
                Arrays.asList(scenarioId, filename, fileId)) != null) {
            return ctx.error(1001, "本场景已有同名文件：" + filename);
        }

        ctx.db.execute(ctx.sql("spec-performance.scenarioFile.rename"),
                Arrays.asList(filename, fileId));

        // 若是「当前脚本」（最新版本文件名 = 旧名），同步改最新版本的文件名——保持 active 匹配。
        // 先查版本号再更新（**不**在 update 的子查询里引用同一张表，避免 MySQL 1093）。
        Map<String, Object> latest = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.maxNonNull"),
                Arrays.asList(scenarioId));
        if (latest != null && latest.get("v") != null) {
            ctx.db.execute(ctx.sql("spec-performance.scriptVersion.rename"),
                    Arrays.asList(filename, scenarioId, ((Number) latest.get("v")).intValue(), oldName));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", fileId);
        result.put("filename", filename);
        return ctx.ok(result);
    }
}
