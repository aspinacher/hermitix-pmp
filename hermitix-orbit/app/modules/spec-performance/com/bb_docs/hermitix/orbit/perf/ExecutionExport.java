package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 导出某次执行的**脚本 + 配置**为一个 zip（`GET .../executions/{id}/export`，需 `scenario:view`）。
 *
 * <p>内容：本次用的**脚本最新版本**（原文件名）+ `scenario.json`（场景配置：线程组 / 压力 / 高级配置 /
 * 引擎）+ `execution.json`（本次运行参数 + 结论 + 报告指标）+ `README.txt`。字节以 **Base64** 放进信封
 * （宿主响应通道只有 JSON，与制品下载同一口径），前端解出来触发下载。</p>
 */
public class ExecutionExport implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getRaw"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }
        Long scenarioId = PerfSupport.asLong(execution.get("scenario_id"));

        try {
            Map<String, Object> scenarioJson = new LinkedHashMap<>();
            Map<String, Object> executionJson = new LinkedHashMap<>();
            byte[] scriptBytes = null;
            String scriptName = "script.jmx";

            if (scenarioId != null) {
                scenarioJson.put("scenario", ctx.db.one(
                        ctx.sql("spec-performance.scenario.get"), Arrays.asList(scenarioId)));
                scenarioJson.put("threadGroups", ctx.db.list(
                        ctx.sql("spec-performance.threadGroup.listAll"),
                        Arrays.asList(scenarioId)));
                scenarioJson.put("pressures", ctx.db.list(
                        ctx.sql("spec-performance.groupPressure.listAll"), Arrays.asList(scenarioId)));
                scenarioJson.put("advanced", ctx.db.one(
                        ctx.sql("spec-performance.advanced.getRaw"), Arrays.asList(scenarioId)));
                scenarioJson.put("engine", ctx.db.one(
                        ctx.sql("spec-performance.engine.getRaw"), Arrays.asList(scenarioId)));

                Map<String, Object> version = ctx.db.one(
                        ctx.sql("spec-performance.scriptVersion.latestAll"),
                        Arrays.asList(scenarioId));
                if (version != null) {
                    Object filename = version.get("filename");
                    if (filename != null && !filename.toString().isBlank()) {
                        scriptName = filename.toString();
                    }
                    Object storedPath = version.get("stored_path");
                    if (storedPath != null) {
                        scriptBytes = ctx.files.read(storedPath.toString());
                    }
                    scenarioJson.put("scriptVersion", version);
                }
            }

            executionJson.put("execution", execution);
            executionJson.put("groups", ctx.db.list(
                    ctx.sql("spec-performance.executionGroup.listAll"), Arrays.asList(executionId)));
            executionJson.put("option", ctx.db.one(
                    ctx.sql("spec-performance.executionOption.getRaw"), Arrays.asList(executionId)));
            executionJson.put("conclusion", ctx.db.one(
                    ctx.sql("spec-performance.conclusion.getRaw"), Arrays.asList(executionId)));
            executionJson.put("report", ctx.db.one(
                    ctx.sql("spec-performance.report.latestAll"),
                    Arrays.asList(executionId)));

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
                if (scriptBytes != null) {
                    put(zip, scriptName, scriptBytes);
                }
                put(zip, "scenario.json", JSON.writeValueAsBytes(scenarioJson));
                put(zip, "execution.json", JSON.writeValueAsBytes(executionJson));
                put(zip, "README.txt", ("本次运行 #" + executionId + " 的脚本与配置导出：\n"
                        + "- " + scriptName + "：本次使用的脚本（最新版本）\n"
                        + "- scenario.json：场景配置（线程组 / 压力 / 高级配置 / 引擎）\n"
                        + "- execution.json：本次运行参数 + 结论 + 报告指标\n").getBytes(StandardCharsets.UTF_8));
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("filename", "execution-" + executionId + ".zip");
            result.put("content", Base64.getEncoder().encodeToString(buffer.toByteArray()));
            return ctx.ok(result);
        } catch (RuntimeException | IOException cause) {
            return ctx.error(1500, "导出失败：" + cause.getMessage());
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        if (bytes != null) {
            zip.write(bytes);
        }
        zip.closeEntry();
    }
}
