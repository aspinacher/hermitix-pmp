package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * RTM 视图（LC-03，设计册 03 §三）：需求 ↔ 用例 ↔ 缺陷 ↔ 里程碑四向矩阵（聚合只读）+ CSV 导出。
 *
 * <p>矩阵数据 = rtm.matrix（本域聚合，覆盖计数来自 link 表）；导出走同一查询拼 CSV，
 * RawBytes 不进 JSON 信封（口径同 DatasetContent）。</p>
 *
 * <p>设计册 §六边界：上游域（用例/缺陷明细）不在时矩阵照常出（计数 0 即「无数据」语义），
 * 需求 CRUD 不受影响——本 handler 不直接跨域查表。</p>
 */
public class RtmHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        List<Map<String, Object>> matrix = ctx.db.list(ctx.sql("rtm.matrix"), List.of(projectId));
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.endsWith("/export")) {
            StringBuilder csv = new StringBuilder("\ufeff");
            csv.append("code,title,priority,status,cases,defects,milestones,reviews\r\n");
            for (Map<String, Object> row : matrix) {
                csv.append(cell(row.get("code"))).append(',')
                        .append(cell(row.get("title"))).append(',')
                        .append(cell(row.get("priority"))).append(',')
                        .append(cell(row.get("status"))).append(',')
                        .append(cell(row.get("caseCount"))).append(',')
                        .append(cell(row.get("defectCount"))).append(',')
                        .append(cell(row.get("milestoneCount"))).append(',')
                        .append(cell(row.get("reviewCount"))).append("\r\n");
            }
            return new RawBytes(200, "text/csv; charset=utf-8",
                    csv.toString().getBytes(StandardCharsets.UTF_8));
        }
        return ctx.ok(matrix);
    }

    private static String cell(Object v) {
        if (v == null) {
            return "";
        }
        String s = String.valueOf(v);
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
