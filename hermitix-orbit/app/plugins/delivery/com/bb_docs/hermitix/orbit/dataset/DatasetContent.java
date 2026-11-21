package com.bb_docs.hermitix.orbit.dataset;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;

import java.util.Arrays;
import java.util.Map;

/**
 * **数据集下载**（GET …/datasets/{id}/content）：从 FileStore 取 CSV 原文——
 * perf 场景参数化材料（JMeter CSV 既有路径）从这取，RawBytes 不进 JSON 信封。
 */
public class DatasetContent implements ApiHandler {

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
        String fileKey = row.get("fileKey") == null ? null : String.valueOf(row.get("fileKey"));
        if (fileKey == null) {
            return ctx.error(1004, "数据集还没有导入过数据（先 import）");
        }
        byte[] bytes = ctx.files.read(fileKey);
        return new RawBytes(200, "text/csv", bytes == null ? new byte[0] : bytes);
    }
}
