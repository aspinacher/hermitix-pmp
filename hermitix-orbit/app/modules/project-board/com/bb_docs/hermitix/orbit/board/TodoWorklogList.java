package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 卡片工时登记 / 列表（`GET` / `POST .../todos/{id}/worklogs`，`board:view` / `todo:worklog`）。
 *
 * <p>工时（H-15）按**次**登记：小时数 + 备注 + 日期（缺省今天）。`GET` 返回 `{ items, totalHours }`，
 * 合计由服务端算（前端不在本地累加，避免漏算 / 溢出）。</p>
 */
public class TodoWorklogList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long todoId = ctx.pathId();

        if (ctx.db.one(ctx.sql("project-board.todo.idExists"),
                Arrays.asList(todoId, projectId, workType)) == null) {
            return ctx.error(1004, "卡片不存在");
        }

        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            Double hours = asDouble(body.get("hours"));
            if (hours == null || hours <= 0) {
                return ctx.error(1001, "请给出正数工时（小时）");
            }
            String workDate = text(body.get("workDate"));
            if (workDate == null) {
                workDate = ctx.now().substring(0, 10);   // 缺省今天（now 形如 yyyy-MM-ddTHH:mm:ss）
            }
            String author = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
            long id = ctx.db.insert(
                    ctx.sql("project-board.todoWorklog.insert"),
                    Arrays.asList(projectId, workType, todoId, hours, text(body.get("note")),
                            workDate, author, ctx.now()));
            BoardSupport.recordActivity(ctx, todoId, "WORKLOG", "登记了 " + trim(hours) + " 小时工时");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> items = ctx.db.list(
                ctx.sql("project-board.todoWorklog.list"),
                Arrays.asList(todoId));
        Map<String, Object> sumRow = ctx.db.one(
                ctx.sql("project-board.todoWorklog.sumHours"),
                Arrays.asList(todoId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("totalHours", sumRow == null ? 0 : sumRow.get("total"));
        return ctx.ok(result);
    }

    /** 去掉浮点尾巴（2.0 → "2"，2.5 → "2.5"）。 */
    private static String trim(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    static Double asDouble(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
