package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 缺陷附件列表（`GET .../defects/{id}/attachments`，需 `defect:view`）。
 *
 * <p>附件本体存对象存储 / 磁盘（经**内核上传口** `POST /api/v1/me/uploads`）；本表只存关联与元数据，
 * 列表里给每条回一个**匿名可读**的取回地址 `/api/v1/public/files/{token}`。</p>
 */
public class DefectAttachments implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long defectId = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(defectId, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("defect.attachment.list"), Arrays.asList(defectId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            item.put("url", "/api/v1/public/files/" + row.get("token"));
            result.add(item);
        }
        return ctx.ok(result);
    }
}
