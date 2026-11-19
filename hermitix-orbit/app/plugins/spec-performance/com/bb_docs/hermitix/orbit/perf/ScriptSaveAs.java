package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把当前编辑中的脚本**另存为一个新的 .jmx 文件**，并设为当前场景脚本
 * （`POST .../scenarios/{id}/script/save-as`，需 `scenario:manage`）。
 *
 * <p>与「保存」（{@link ScriptSave}，只生成新**版本**）不同：另存会**新建一条脚本文件**
 * （进「选择 JMX 脚本」的文件列表，可单独启用 / 删除），再记为新的脚本版本使其成为「当前脚本」。
 * 版本直接引用这份文件（不复制），与 {@link ScenarioFileActivate} 同一口径。</p>
 */
public class ScriptSaveAs implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String filename = PerfSupport.text(body.get("filename"), null);
        if (filename == null || filename.trim().isEmpty()) {
            return ctx.error(1001, "请给出文件名");
        }
        filename = filename.trim();
        String content = body.get("content") == null ? null : body.get("content").toString();
        if (content == null || content.trim().isEmpty()) {
            return ctx.error(1001, "脚本内容不能为空");
        }
        if (ctx.db.one(ctx.sql("spec-performance.scenarioFile.idByName"),
                Arrays.asList(scenarioId, filename)) != null) {
            return ctx.error(1001, "本场景已有同名文件：" + filename);
        }

        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        String stored = ctx.files.save("perf/" + projectId + "/scenario-" + scenarioId, filename, bytes);
        String now = ctx.now();
        String creator = ctx.user == null ? null : ctx.user.get("username").toString();
        // S-217Ⓑ：另存 kind 按扩展名推断（.jmx→JMX，.js→JS；其他回落 JMX 保持兼容）——
        // k6 脚本「另存」不再被记成 JMX 文件
        String lowerName = filename == null ? "" : filename.toLowerCase();
        String saveKind = lowerName.endsWith(".js") ? "JS" : "JMX";
        long fileId = ctx.db.insert(
                ctx.sql("spec-performance.scenarioFile.insert"),
                Arrays.asList(projectId, workType, scenarioId, saveKind, filename, stored,
                        (long) bytes.length, creator, now));

        Map<String, Object> maxRow = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.maxVersion"),
                Arrays.asList(scenarioId));
        int nextVersion = ((Number) maxRow.get("v")).intValue() + 1;
        ctx.db.insert(
                ctx.sql("spec-performance.scriptVersion.insert"),
                Arrays.asList(scenarioId, nextVersion, filename, stored, "另存为", creator, now));
        ctx.db.execute(ctx.sql("spec-performance.scenario.updateScriptPath"),
                Arrays.asList(stored, now, scenarioId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fileId", fileId);
        result.put("version", nextVersion);
        result.put("filename", filename);
        return ctx.ok(result);
    }
}
