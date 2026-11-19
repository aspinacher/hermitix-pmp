package com.bb_docs.hermitix.orbit.report;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 报告的**软删 / 归档**（`DELETE .../reports/{id}` / `POST .../reports/{id}/archive`，需 `report:manage`）。
 *
 * <p>`report` 主表**不加列**（守「建表只建不改」）——状态放扩展表 `report_ext`（一份报告一行）：
 * **软删**（`is_deleted=1`，列表不再显示）与**归档**（`archived=1`，列表里置灰/可筛）。</p>
 */
public class ReportManage implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("report.manage.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "报告不存在");
        }

        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        Map<String, Object> body = ctx.request.body();
        Integer deleted = "DELETE".equals(method) ? 1 : null;
        Integer archived = body.get("archived") == null ? null : (truthy(body.get("archived")) ? 1 : 0);
        String now = ctx.now();

        if (ctx.db.one(ctx.sql("report.manage.extExists"), Arrays.asList(id)) == null) {
            ctx.db.insert(ctx.sql("report.manage.extInsert"),
                    Arrays.asList(id, deleted == null ? 0 : deleted, archived == null ? 0 : archived, now));
        } else {
            if (deleted != null) {
                ctx.db.execute(ctx.sql("report.manage.extDelete"),
                        Arrays.asList(deleted, now, id));
            }
            if (archived != null) {
                ctx.db.execute(ctx.sql("report.manage.extArchive"),
                        Arrays.asList(archived, now, id));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        if (value == null) {
            return false;
        }
        String text = value.toString();
        return "true".equalsIgnoreCase(text) || "1".equals(text);
    }
}
