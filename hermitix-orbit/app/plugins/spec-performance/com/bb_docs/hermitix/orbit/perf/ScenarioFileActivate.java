package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把某个 JMX 文件启用为**当前场景脚本**（`POST .../scenarios/{id}/files/{fileId}/activate`，需 `scenario:manage`）。
 *
 * <p>对应 MeterSphere 场景列表里的「Enable/Disable」开关：场景里可存多份 .jmx，启用哪个就以哪个压测。
 * 实现是把它记为**新的脚本版本**（脚本版本链是「当前脚本」的唯一事实来源），并把场景的
 * `script_path` 指向它——不复制文件，版本直接引用原文件。</p>
 */
public class ScenarioFileActivate implements ApiHandler {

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
                ctx.sql("spec-performance.scenarioFile.detailInScenario"),
                Arrays.asList(fileId, scenarioId, projectId, workType));
        if (file == null) {
            return ctx.error(1004, "文件不存在");
        }
        // S-217Ⓑ：脚本类 kind（JMX/JS）均可激活为当前场景脚本——k6 等引擎的脚本不再是二等公民
        String fileKind = String.valueOf(file.get("kind"));
        if (!"JMX".equals(fileKind) && !"JS".equals(fileKind)) {
            return ctx.error(1001, "只有脚本文件（JMX / JS）可以启用为当前场景");
        }

        Map<String, Object> maxRow = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.maxVersion"),
                Arrays.asList(scenarioId));
        int nextVersion = ((Number) maxRow.get("v")).intValue() + 1;
        String now = ctx.now();

        ctx.db.insert(
                ctx.sql("spec-performance.scriptVersion.insert"),
                Arrays.asList(scenarioId, nextVersion, file.get("filename"), file.get("storedPath"),
                        "启用该场景", ctx.user == null ? null : ctx.user.get("username"), now));
        ctx.db.execute(ctx.sql("spec-performance.scenario.updateScriptPath"),
                Arrays.asList(file.get("storedPath"), now, scenarioId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", nextVersion);
        result.put("filename", file.get("filename"));
        return ctx.ok(result);
    }
}
