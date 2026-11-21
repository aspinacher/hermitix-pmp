package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 上传场景文件（`POST .../scenarios/{id}/files`，需 `scenario:manage`）；multipart 字段 `file` + `kind`。 */
public class FileUpload implements ApiHandler {

    /**
     * 各类型允许的文件后缀（小写，含点）。
     *
     * <p>`JAR`（扩展包）除 `.jar` 外还接受**本地库** `.so` / `.dll` / `.dylib`——
     * JMeter 的扩展不只有 Java 写的，C 写的本地库也要能上传。</p>
     * <p>`HOSTS` 不做后缀校验（这类文件常常就叫 `hosts`）。</p>
     */
    private static final Map<String, List<String>> KIND_EXTENSIONS = new LinkedHashMap<>();

    static {
        KIND_EXTENSIONS.put("JMX", List.of(".jmx"));
        // S-217Ⓑ：k6 等引擎的脚本格式（scriptFormat=js → 上传 kind=JS）——脚本管理多格式化的服务端前提
        KIND_EXTENSIONS.put("JS", List.of(".js"));
        // 参数化文件也接受**压缩包**：包里每个 .csv / .txt 会解出来各自成为一条参数化文件（见 extractArchive）
        KIND_EXTENSIONS.put("DATA", List.of(".csv", ".txt", ".zip"));
        KIND_EXTENSIONS.put("JAR", List.of(".jar", ".so", ".dll", ".dylib"));
        KIND_EXTENSIONS.put("CONFIG", List.of(".properties", ".conf", ".config"));
        KIND_EXTENSIONS.put("HOSTS", List.of());
    }

    /** 压缩包解压上限：条目数与总字节数（防 zip 炸弹）。 */
    private static final int ZIP_MAX_ENTRIES = 500;
    private static final long ZIP_MAX_BYTES = 64L * 1024 * 1024;


    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        MultiPartForm.UploadedFile uploaded = ctx.request.file("file");
        if (uploaded == null) {
            return ctx.error(1001, "请上传文件（表单字段名 file）");
        }
        String kindField = ctx.request.field("kind");
        String kind = (kindField == null || kindField.trim().isEmpty() ? "JMX" : kindField.trim()).toUpperCase();
        if (!KIND_EXTENSIONS.containsKey(kind)) {
            return ctx.error(1001, "kind 只能是 " + String.join(" / ", KIND_EXTENSIONS.keySet()));
        }
        // **按类型校验后缀**：传错类型（比如把 .jmx 当参数化文件）会在装载时才炸，不如上传时就拦住
        List<String> allowed = KIND_EXTENSIONS.get(kind);
        if (!allowed.isEmpty() && allowed.stream().noneMatch(
                suffix -> uploaded.fileName.toLowerCase().endsWith(suffix))) {
            return ctx.error(1001, "「" + kind + "」只接受 " + String.join(" / ", allowed)
                    + " 后缀的文件：" + uploaded.fileName);
        }

        // **同名冲突**（工作 C）：同名文件已存在且未带 `overwrite` → 返回 1005；
        // 前端确认「覆盖」后带 `overwrite=true` 重传，此时先删旧记录（列表只留一条）。
        boolean overwrite = flag(ctx.request.field("overwrite"));

        // 参数化文件的**压缩包**：解出里面的 .csv / .txt，各成一条参数化文件（随后可在行内配 CSV 分割 / 表头）
        if ("DATA".equals(kind) && uploaded.fileName.toLowerCase().endsWith(".zip")) {
            return extractArchive(ctx, projectId, workType, scenarioId, uploaded, overwrite);
        }

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.idByNameKind"),
                Arrays.asList(scenarioId, kind, uploaded.fileName));
        if (existing != null) {
            if (!overwrite) {
                return ctx.error(1005, "已存在同名文件：" + uploaded.fileName);
            }
            ctx.db.execute(ctx.sql("spec-performance.scenarioFile.delete"), Arrays.asList(existing.get("id")));
        }

        String stored = ctx.files.save("perf/" + projectId + "/scenario-" + scenarioId,
                uploaded.fileName, uploaded.content);
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("spec-performance.scenarioFile.insert"),
                Arrays.asList(projectId, workType, scenarioId, kind, uploaded.fileName, stored,
                        uploaded.content == null ? 0 : uploaded.content.length,
                        ctx.user == null ? null : ctx.user.get("username"), now));

        // 上传 JMX 也记一版脚本（脚本版本链是 .jmx 的唯一事实来源，便于对比与回滚）
        if ("JMX".equals(kind)) {
            Map<String, Object> maxRow = ctx.db.one(
                    ctx.sql("spec-performance.scriptVersion.maxVersion"),
                    Arrays.asList(scenarioId));
            int nextVersion = ((Number) maxRow.get("v")).intValue() + 1;
            ctx.db.insert(
                    ctx.sql("spec-performance.scriptVersion.insert"),
                    Arrays.asList(scenarioId, nextVersion, uploaded.fileName, stored, "上传",
                            ctx.user == null ? null : ctx.user.get("username"), now));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("kind", kind);
        result.put("filename", uploaded.fileName);
        result.put("size", uploaded.content == null ? 0 : uploaded.content.length);
        return ctx.ok(result);
    }

    /**
     * 解压参数化文件压缩包：把包里的 `.csv` / `.txt` **各解成一条参数化文件**——这样每个文件都能
     * 单独配「CSV 分割 / 包含表头」（CSV 设置是按文件存的，见 `perf_csv_dataset`）。
     *
     * <p>只取 `.csv` / `.txt`，目录与其它后缀跳过并计数；同名冲突与单文件上传一致（未带 `overwrite` 报 1005）。
     * 有条目数 / 总字节上限，防 zip 炸弹。</p>
     */
    private Object extractArchive(ScriptContext ctx, long projectId, String workType, long scenarioId,
                                  MultiPartForm.UploadedFile uploaded, boolean overwrite) {
        List<String> names = new ArrayList<>();
        List<byte[]> contents = new ArrayList<>();
        int skipped = 0;
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(uploaded.content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String path = entry.getName().replace('\\', '/');
                String base = path.substring(path.lastIndexOf('/') + 1);
                String lower = base.toLowerCase(Locale.ROOT);
                if (base.isEmpty() || (!lower.endsWith(".csv") && !lower.endsWith(".txt"))) {
                    skipped++;
                    continue;
                }
                if (names.size() >= ZIP_MAX_ENTRIES || total > ZIP_MAX_BYTES) {
                    return ctx.error(1001, "压缩包太大（最多 " + ZIP_MAX_ENTRIES + " 个文件 / "
                            + (ZIP_MAX_BYTES / 1024 / 1024) + "MB）");
                }
                byte[] bytes = zip.readAllBytes();
                total += bytes.length;
                names.add(base);
                contents.add(bytes);
            }
        } catch (IOException ex) {
            return ctx.error(1001, "压缩包读取失败：" + ex.getMessage());
        }
        if (names.isEmpty()) {
            return ctx.error(1001, "压缩包里没有可用的参数化文件（只取 .csv / .txt）");
        }
        // 同名冲突：与单文件上传一致——任一同名且未确认覆盖 → 1005，前端确认后带 overwrite=true 重传
        if (!overwrite) {
            List<String> conflicts = new ArrayList<>();
            for (String name : names) {
                if (ctx.db.one(ctx.sql("spec-performance.scenarioFile.idDataByName"),
                        Arrays.asList(scenarioId, name)) != null) {
                    conflicts.add(name);
                }
            }
            if (!conflicts.isEmpty()) {
                return ctx.error(1005, "压缩包内有同名文件：" + String.join("、", conflicts));
            }
        }
        String now = ctx.now();
        String creator = ctx.user == null ? null : ctx.user.get("username").toString();
        List<Object> ids = new ArrayList<>();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            Map<String, Object> existing = ctx.db.one(ctx.sql("spec-performance.scenarioFile.idDataByName"),
                    Arrays.asList(scenarioId, name));
            if (existing != null) {
                ctx.db.execute(ctx.sql("spec-performance.scenarioFile.delete"), Arrays.asList(existing.get("id")));
            }
            byte[] bytes = contents.get(index);
            String stored = ctx.files.save("perf/" + projectId + "/scenario-" + scenarioId, name, bytes);
            ids.add(ctx.db.insert(ctx.sql("spec-performance.scenarioFile.insertData"),
                    Arrays.asList(projectId, workType, scenarioId, name, stored, bytes.length, creator, now)));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", ids.get(0));
        result.put("ids", ids);
        result.put("kind", "DATA");
        result.put("files", names);
        result.put("skipped", skipped);
        return ctx.ok(result);
    }

    /** 表单字段 → 布尔（"true" / "1" / "on" 为真）。 */
    private static boolean flag(String value) {
        return value != null && ("true".equalsIgnoreCase(value) || "1".equals(value) || "on".equalsIgnoreCase(value));
    }
}
