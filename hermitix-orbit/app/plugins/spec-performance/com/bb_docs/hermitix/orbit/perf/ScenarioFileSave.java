package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **在线编辑**场景文件内容（`PUT .../files/{fileId}/content`，需 `scenario:manage`）——S-117。
 *
 * <p>资源文件（参数化 .csv/.txt、配置文件…）此前只能「下载 → 本地改 → 重传」。这里**就地写回**：
 * 内容以 **Base64** 进（与读口 {@link ScenarioFileContent} 对称，二进制安全）。</p>
 *
 * <p><b>为什么不给 FileStore 加 write-by-key</b>：{@code FileStore.save(namespace, filename, content)} 的
 * key 由 namespace + filename **确定性**推导（本地与 S3 同一 {@code buildKey}），故按 {@code FileUpload}
 * 同口径重算命名空间再 save 即**原地覆盖**；万一与旧 key 不一致（重命名只改了库里的 filename、没挪存储），
 * 则顺带把行指向新 key 并删掉旧对象——**不动核心 FileStore 接口**。</p>
 */
public class ScenarioFileSave implements ApiHandler {

    /** 上限：内容走 JSON 信封（Base64 膨胀 ~1.33×），太大就该下载到本地改后重传。 */
    private static final int MAX_BYTES = 5 * 1024 * 1024;

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long fileId = ctx.pathId("fileId");

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.editInfo"),
                Arrays.asList(fileId, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "文件不存在");
        }

        Object raw = ctx.request.body().get("content");
        String content = raw == null ? null : raw.toString();
        if (content == null || content.isEmpty()) {
            return ctx.error(1001, "文件内容不能为空");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(content);
        } catch (IllegalArgumentException error) {
            return ctx.error(1001, "内容不是合法的 Base64");
        }
        if (bytes.length > MAX_BYTES) {
            return ctx.error(1001,
                    "文件过大（>" + (MAX_BYTES / 1024 / 1024) + "MB）——请下载到本地改后重新上传");
        }

        String filename = String.valueOf(row.get("filename"));
        String oldPath = row.get("storedPath") == null ? null : String.valueOf(row.get("storedPath"));
        long scenarioId = ((Number) row.get("scenarioId")).longValue();
        // 与 FileUpload 同口径的命名空间（key 由它 + filename 确定性推导）
        String namespace = "perf/" + projectId + "/scenario-" + scenarioId;
        String newPath = ctx.files.save(namespace, filename, bytes);

        // 重命名只改了库里的 filename、没挪存储 → 重算的 key 可能与旧 key 不同：
        // 把行改指新 key，并尽量删掉旧对象（删不掉不影响正确性）。
        if (oldPath != null && !oldPath.equals(newPath)) {
            ctx.db.execute(ctx.sql("spec-performance.scenarioFile.setStoredPath"),
                    Arrays.asList(newPath, fileId));
            try {
                ctx.files.delete(oldPath);
            } catch (RuntimeException ignore) {
                // 行已指向新 key，旧对象残留无害
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filename", filename);
        result.put("size", bytes.length);
        result.put("storedPath", newPath);
        return ctx.ok(result);
    }
}
