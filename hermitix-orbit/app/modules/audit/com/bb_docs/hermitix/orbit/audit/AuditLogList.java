package com.bb_docs.hermitix.orbit.audit;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 审计日志列表（`GET /api/v1/audit-logs`，需 `system:audit:view`）：分页 + 关键词。写入在请求后钩子里。 */
public class AuditLogList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("audit.auditLogList.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("audit.auditLogList.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("audit.auditLogList.list") + where + ctx.sql("audit.auditLogList.listOrder"),
                ctx.sql("audit.auditLogList.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        for (Map<String, Object> row : rows) {
            Object success = row.get("success");
            row.put("success", success == null ? null : AuditSupport.truthy(success));
        }
        return ctx.ok(page);
    }
}
