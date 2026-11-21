package com.bb_docs.hermitix.orbit.dataset;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * **数据集导入**（POST …/datasets/{id}/import，S-220 MVP）：CSV（Base64）→ 解析 →
 * **强制脱敏**（16 册 §四纪律 1：生产数据未脱敏不入库；开关 dataset.import.sanitize
 * 默认强制，值 off 才放行裸数据）→ FileStore（行不进库）→ 回写列 / 行数 / file_key。
 */
public class DatasetImport implements ApiHandler {

    /** MVP 上限（内容走 JSON 信封，Base64 膨胀约 1.33 倍）：2MB 原文，约几万行小表。 */
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("dataset.get"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "数据集不存在");
        }
        Object raw = ctx.request.body().get("content");
        if (raw == null || raw.toString().isEmpty()) {
            return ctx.error(1001, "CSV 内容不能为空（Base64）");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(raw.toString());
        } catch (IllegalArgumentException error) {
            return ctx.error(1001, "内容不是合法的 Base64");
        }
        if (bytes.length > MAX_BYTES) {
            return ctx.error(1001, "文件过大（超过 2MB）——MVP 上限；大数量走 agent 侧生成（16 册 §三①）");
        }
        String csv = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        DatasetCsv.Parsed parsed = DatasetCsv.parse(csv);
        if (parsed.columns().isEmpty() || parsed.rows().isEmpty()) {
            return ctx.error(1001, "CSV 需要表头行 + 至少一行数据");
        }
        boolean sanitize = sanitizeOn(ctx);
        List<List<String>> rows = sanitize ? DatasetCsv.sanitize(parsed.columns(), parsed.rows()) : parsed.rows();
        String out = DatasetCsv.toCsv(parsed.columns(), rows);

        String namespace = "dataset/" + projectId;
        String filename = String.valueOf(row.get("name")) + ".csv";
        String fileKey = ctx.files.save(namespace, filename, out.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ctx.db.execute(ctx.sql("dataset.setImportMeta"),
                Arrays.asList(toJson(parsed.columns()), rows.size(), fileKey, sanitize ? 1 : 0, ctx.now(), id));
        return ctx.ok(Map.of("rowCount", rows.size(), "columns", parsed.columns(), "sanitized", sanitize));
    }

    /** 脱敏开关（16 册：管理员开关默认强制）——sys_config 缺失 / 值非 off 都按强制。 */
    private boolean sanitizeOn(ScriptContext ctx) {
        try {
            Map<String, Object> cfg = ctx.db.one(ctx.sql("dataset.importSanitizeConfig"), List.of());
            return cfg == null || !"off".equalsIgnoreCase(String.valueOf(cfg.get("configValue")));
        } catch (RuntimeException ignore) {
            return true;
        }
    }

    private static String toJson(List<String> columns) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(columns.get(i).replace("\\", "\\\\").replace("\"", "\\\\\"")).append('"');
        }
        return sb.append(']').toString();
    }
}
