package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 分析案详情 / 编辑 / 删除（`GET` / `PUT` / `DELETE .../diag-cases/{id}`）。 */
public class DiagCaseItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("diagnosis.caseItem.select"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "分析案不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("diagnosis.caseItem.delete"),
                    Arrays.asList(ctx.now(), id));
            return ctx.ok(Map.of("deleted", 1));
        }
        if ("PUT".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = DiagSupport.text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出标题");
            }
            ctx.db.execute(ctx.sql("diagnosis.caseItem.update"),
                    Arrays.asList(title, DiagSupport.text(body.get("symptom")),
                            DiagCaseList.statusOf(body.get("status")), DiagSupport.text(body.get("tags")),
                            ctx.now(), id));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }
        return ctx.ok(row);
    }
}
