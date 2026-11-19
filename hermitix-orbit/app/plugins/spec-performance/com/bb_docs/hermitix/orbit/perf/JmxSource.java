package com.bb_docs.hermitix.orbit.perf;

import java.nio.charset.StandardCharsets;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 脚本来源：**版本链优先**，其次上传的 .jmx 文件（`perf_script_version` → `perf_scenario_file`）。 */
final class JmxSource {

    private JmxSource() {
    }

    /** @return `[filename, storedPath]`；都没有返回 null。**优先「生效版本」**（S-18），否则最新版本。 */
    static Map<String, Object> latestScript(ScriptContext ctx, long scenarioId, long projectId, String workType) {
        Map<String, Object> active = ctx.db.one(
                ctx.sql("spec-performance.activeScript.get"), Arrays.asList(scenarioId));
        if (active != null && active.get("versionId") != null) {
            Map<String, Object> picked = ctx.db.one(
                    ctx.sql("spec-performance.scriptVersion.byId"),
                    Arrays.asList(active.get("versionId"), scenarioId, projectId, workType));
            if (picked != null) {
                return picked;
            }
        }
        Map<String, Object> version = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.latestPath"),
                Arrays.asList(scenarioId, projectId, workType));
        if (version != null) {
            return version;
        }
        return ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.latestJmx"),
                Arrays.asList(scenarioId, projectId, workType));
    }

    /** 读取脚本 XML 文本；来源不存在返回 null。**S-103：工作副本优先**（编辑器所见即所编）。 */
    static String read(ScriptContext ctx, long scenarioId, long projectId, String workType) {
        String draft = ScriptDraft.draftContent(ctx, scenarioId);
        if (draft != null) {
            return draft;
        }
        Map<String, Object> source = latestScript(ctx, scenarioId, projectId, workType);
        if (source == null) {
            return null;
        }
        return new String(ctx.files.read((String) source.get("storedPath")), StandardCharsets.UTF_8);
    }

    /** 空 Map 帮助器（避免 Map.of 不支持 null）。 */
    static Map<String, Object> emptyMap() {
        return new LinkedHashMap<>();
    }
}
