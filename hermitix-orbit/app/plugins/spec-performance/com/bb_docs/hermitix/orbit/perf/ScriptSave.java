package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 保存 JMeter 脚本（`PUT .../scenarios/{id}/script`，需 `scenario:manage`）。
 *
 * <p><b>S-103：写入「工作副本」、不产生版本</b>——点「保存」由 {@code POST .../script/commit} 提交成一版。
 * 这样「编辑脚本」期间的每一步都不再悄悄多出版本。</p>
 */
public class ScriptSave implements ApiHandler {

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
        String content = body.get("content") == null ? null : body.get("content").toString();
        if (content == null || content.trim().isEmpty()) {
            return ctx.error(1001, "脚本内容不能为空");
        }
        Object filenameValue = body.get("filename");
        String filename = (filenameValue == null || filenameValue.toString().trim().isEmpty()
                ? "scenario.jmx" : filenameValue.toString().trim());

        // S-103：文本改动也先落**工作副本**（不产生版本）；点「保存」由 /script/commit 提交成版本
        ScriptDraft.write(ctx, scenarioId, filename, content);

        // S-187 服务端兜底：引擎由内容识别。前端已判过一次，这里再判一次防绕过——判得出就以**内容为准**
        // 回写 engine；判不出**不硬塞**（可能本就是自定义引擎的脚本），只把结果回报给调用方。
        ScriptEngineDetect.Detection detection = ScriptEngineDetect.detect(content, PerfSupport.engines(ctx));
        Map<String, Object> scenario = ctx.db.one(ctx.sql("spec-performance.scenario.get"), Arrays.asList(scenarioId));
        String currentEngine = scenario == null ? null : PerfSupport.text(scenario.get("engine"), null);
        String engine = currentEngine;
        if (detection.found() && !detection.engineId().equals(currentEngine)) {
            ctx.db.execute(ctx.sql("spec-performance.scenario.updateEngine"),
                    Arrays.asList(detection.engineId(), ctx.now(), scenarioId));
            engine = detection.engineId();
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("draft", true);
        result.put("filename", filename);
        result.put("engine", engine);
        result.put("detectedEngine", detection.engineId());
        result.put("detectReason", detection.reason());
        return ctx.ok(result);
    }
}
