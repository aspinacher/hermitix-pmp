package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分析案列表 / 新建（`GET` / `POST .../diag-cases`，`diag:view` / `diag:manage`）。
 *
 * <p>项目级（`project_id` + `work_type`）。一个分析案 = 一次问题的排查工作区：标题 + 现象 + 线索。
 * `GET` 一并带出**线索条数**，可按 `status` / `keyword` 过滤。</p>
 */
public class DiagCaseList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = DiagSupport.text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出标题");
            }
            String now = ctx.now();
            long id = ctx.db.insert(
                    ctx.sql("diagnosis.caseList.insert"),
                    Arrays.asList(projectId, workType, title, DiagSupport.text(body.get("symptom")),
                            statusOf(body.get("status")), DiagSupport.text(body.get("tags")),
                            ctx.user == null ? null : ctx.user.get("username"), now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Object> params = new ArrayList<>(Arrays.asList(projectId, workType));
        String where = ctx.sql("diagnosis.caseList.where");
        String status = DiagSupport.text(ctx.request.param("status"));
        if (status != null) {
            where += ctx.sql("diagnosis.caseList.whereStatus");
            params.add(statusOf(status));
        }
        String keyword = DiagSupport.text(ctx.request.param("keyword"));
        if (keyword != null) {
            where += ctx.sql("diagnosis.caseList.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("diagnosis.caseList.list") + where + ctx.sql("diagnosis.caseList.order"),
                params);
        return ctx.ok(rows);
    }

    /** 归一化状态：OPEN / ANALYZING / RESOLVED。 */
    static String statusOf(Object value) {
        String status = value == null ? null : value.toString().trim().toUpperCase(java.util.Locale.ROOT);
        return status != null && List.of("OPEN", "ANALYZING", "RESOLVED").contains(status) ? status : "OPEN";
    }
}
