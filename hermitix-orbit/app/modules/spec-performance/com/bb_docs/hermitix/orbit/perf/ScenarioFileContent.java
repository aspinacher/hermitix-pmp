package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 读取场景文件内容（`GET .../files/{fileId}/content`，需 `scenario:view`）——资源文件的**下载**。
 *
 * <p>内容以 **Base64** 放在统一信封里返回：宿主的响应通道只有 JSON 信封（没有裸字节通道），
 * 前端解 Base64 后用 Blob 触发下载。适合 JMX / CSV / 配置这类小文件；大扩展包（jar）不适合走这里。</p>
 */
public class ScenarioFileContent implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long fileId = ctx.pathId("fileId");

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.namePath"),
                Arrays.asList(fileId, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "文件不存在");
        }

        byte[] content;
        try {
            content = ctx.files.read((String) row.get("storedPath"));
        } catch (Exception error) {
            throw ApiException.business("文件内容不可读：" + error.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filename", row.get("filename"));
        result.put("size", content == null ? 0 : content.length);
        result.put("content", content == null ? "" : Base64.getEncoder().encodeToString(content));
        return ctx.ok(result);
    }
}
