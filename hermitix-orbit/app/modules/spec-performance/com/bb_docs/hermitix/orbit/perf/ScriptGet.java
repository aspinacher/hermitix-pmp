package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 读取当前 JMeter 脚本内容（`GET .../scenarios/{id}/script`，需 `scenario:view`）。
 *
 * <p><b>S-103</b>：取「**工作副本**优先、否则生效版本」（{@link ScriptDraft#current}）——编辑器所见即所编；
 * `draft=true` 表示有**未保存**（未成版本）的改动，前端据此提示「未保存」。</p>
 */
public class ScriptGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> current = ScriptDraft.current(ctx, scenarioId, projectId, workType);
        if (current == null) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("content", null);
            empty.put("draft", false);
            return ctx.ok(empty);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", current.get("content"));
        result.put("filename", current.get("filename"));
        // 有工作副本＝有未保存改动
        result.put("draft", ScriptDraft.draftContent(ctx, scenarioId) != null);
        return ctx.ok(result);
    }
}
