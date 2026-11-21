package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 脚本**工作副本**（S-103）：编辑器里的改动（元件增删改 / 改属性 / 改正文）**先落工作副本、不产生版本**；
 * 点「保存」才 {@link #commit} 成一版脚本（提交后工作副本清空）。
 *
 * <p><b>读</b>：{@link #current}——有工作副本以它为准（**编辑器所见即所编**），否则回落「生效版本」。
 * 于是老场景（无工作副本）行为不变。</p>
 */
final class ScriptDraft {

    private ScriptDraft() {
    }

    /** 当前脚本（`{filename, content}`）：**工作副本优先**，否则生效版本；都没有返回 null。 */
    static Map<String, Object> current(ScriptContext ctx, long scenarioId, long projectId, String workType) {
        Map<String, Object> draft = ctx.db.one(
                ctx.sql("spec-performance.scriptDraft.get"), Arrays.asList(scenarioId));
        if (draft != null && draft.get("content") != null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("filename", draft.get("filename"));
            result.put("content", draft.get("content").toString());
            return result;
        }
        Map<String, Object> source = JmxSource.latestScript(ctx, scenarioId, projectId, workType);
        if (source == null) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filename", source.get("filename"));
        result.put("content", new String(ctx.files.read((String) source.get("storedPath")),
                StandardCharsets.UTF_8));
        return result;
    }

    /** 读工作副本**正文**（有则返回；无则 null）——给"是否有未保存改动"用。 */
    static String draftContent(ScriptContext ctx, long scenarioId) {
        Map<String, Object> draft = ctx.db.one(
                ctx.sql("spec-performance.scriptDraft.get"), Arrays.asList(scenarioId));
        return draft == null || draft.get("content") == null ? null : draft.get("content").toString();
    }

    /** 写工作副本（**不产生版本**）。 */
    static void write(ScriptContext ctx, long scenarioId, String filename, String content) {
        int updated = ctx.db.execute(ctx.sql("spec-performance.scriptDraft.update"),
                Arrays.asList(filename, content, ctx.now(), scenarioId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.scriptDraft.insert"),
                    Arrays.asList(scenarioId, filename, content, ctx.now()));
        }
    }

    /** 把工作副本**提交成一版脚本**（点「保存」时调）：无可提交返回 **-1**，否则返回新版本号。 */
    static int commit(ScriptContext ctx, long scenarioId, String note) {
        Map<String, Object> draft = ctx.db.one(
                ctx.sql("spec-performance.scriptDraft.get"), Arrays.asList(scenarioId));
        if (draft == null || draft.get("content") == null) {
            return -1;
        }
        String filename = draft.get("filename") == null ? "scenario.jmx" : draft.get("filename").toString();
        int version = PerfSupport.saveScriptVersion(ctx, scenarioId, filename,
                draft.get("content").toString(), note == null ? "保存" : note);
        ctx.db.execute(ctx.sql("spec-performance.scriptDraft.delete"), Arrays.asList(scenarioId));
        return version;
    }
}
