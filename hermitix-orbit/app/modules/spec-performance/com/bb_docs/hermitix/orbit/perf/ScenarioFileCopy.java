package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把**本项目其他场景**的文件复制到本场景（`POST .../scenarios/{id}/files/copy`，需 `scenario:manage`）。
 *
 * <p>弹窗切到「本项目」范围后，选中的文件通过它落到当前场景：读原内容、另存一份、记一条本场景的文件。
 * **字段隔离**并没有被打破——仍然只有本场景能直接用它；复制是为了"别处传过的不用再传一遍"。</p>
 *
 * <p>幂等：源文件已经属于本场景时直接返回，不重复复制。</p>
 */
public class ScenarioFileCopy implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Long fileId = PerfSupport.asLong(ctx.request.body().get("fileId"));
        if (fileId == null) {
            return ctx.error(1001, "请给出要复制的文件（fileId）");
        }
        Map<String, Object> source = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.detailScoped"),
                Arrays.asList(fileId, projectId, workType));
        if (source == null) {
            return ctx.error(1004, "文件不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        if (((Number) source.get("scenarioId")).longValue() == scenarioId) {
            result.put("id", fileId);
            result.put("filename", source.get("filename"));
            result.put("copied", false);
            return ctx.ok(result);
        }

        byte[] content = ctx.files.read((String) source.get("storedPath"));
        String stored = ctx.files.save("perf/" + projectId + "/scenario-" + scenarioId,
                source.get("filename").toString(), content);
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("spec-performance.scenarioFile.insert"),
                Arrays.asList(projectId, workType, scenarioId, source.get("kind"), source.get("filename"),
                        stored, content == null ? 0 : content.length,
                        ctx.user == null ? null : ctx.user.get("username"), now));

        result.put("id", id);
        result.put("filename", source.get("filename"));
        result.put("copied", true);
        return ctx.ok(result);
    }
}
