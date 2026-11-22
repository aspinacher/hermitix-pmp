package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 工时登记（LC-05，设计册 06）：迭代内嵌的工时 CRUD——一个 handler 按 method 分派。
 *
 * <p>路由（module.json）：GET/POST .../sprints/{id}/timesheets（列表/登记）；
 * DELETE .../sprints/{id}/timesheets/{tid}（撤销登记，id+sprint_id 双条件删除）。</p>
 *
 * <p>口径（设计册 §三边界）：工时日期超出迭代窗口**允许登记**但响应里带 {@code warn}
 * 字段提示（保存即警示由前端呈现；后端给依据）——与干系人缺联系方式的 warn 同构。</p>
 */
public class TimesheetHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        // 迭代归属校验：路径里的 sprint id 必须属于本项目
        long sprintId = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> sprint = ctx.db.one(ctx.sql("sprint.get"), List.of(sprintId, projectId));
        if (sprint == null) {
            return ctx.error(1004, "迭代不存在");
        }
        // 子资源路径 .../timesheets/{tid} 时 tid 存在
        String tidRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("tid");
        boolean hasTid = tidRaw != null && !tidRaw.isBlank();
        switch (method) {
            case "GET":
                return ctx.ok(ctx.db.list(ctx.sql("timesheet.list"), List.of(sprintId)));
            case "POST":
                return register(ctx, sprintId, sprint, body(ctx));
            case "DELETE":
                if (!hasTid) {
                    return ctx.error(1001, "缺少登记 id");
                }
                ctx.db.execute(ctx.sql("timesheet.delete"), Arrays.asList(Long.parseLong(tidRaw), sprintId));
                return ctx.ok(Map.of("deleted", true));
            default:
                return ctx.error(1001, "不支持的方法 " + method);
        }
    }

    private Object register(ScriptContext ctx, long sprintId, Map<String, Object> sprint,
                            Map<String, Object> body) {
        String member = text(body.get("member"));
        if (member == null || member.isBlank()) {
            return ctx.error(1001, "缺少 member");
        }
        String workDate = text(body.get("workDate"));
        if (workDate == null || workDate.isBlank()) {
            return ctx.error(1001, "缺少 workDate");
        }
        Double hours = hoursOf(body.get("hours"));
        if (hours == null || hours <= 0) {
            return ctx.error(1001, "hours 须为大于 0 的数值");
        }
        if (hours > 9999.9) {
            return ctx.error(1001, "hours 超出列上限 9999.9");
        }
        // 设计册 §三边界：日期超出迭代窗口 → 照常登记，但带 warn 回执（前端警示依据）
        String warn = windowWarn(sprint, workDate);
        List<Object> params = new ArrayList<>();
        params.add(sprintId);
        params.add(member);
        params.add(workDate);
        params.add(hours);
        params.add(text(body.get("note")));
        params.add(text(body.get("cardRef")));
        params.add(ctx.now());
        long id = ctx.db.insert(ctx.sql("timesheet.insert"), params);
        Map<String, Object> saved = ctx.db.one(ctx.sql("timesheet.get"), Arrays.asList(id, sprintId));
        return ctx.ok(withWarn(saved, warn));
    }

    /** 迭代窗口外提示：起止任一在位且 workDate 落在外侧即 warn（日期均 ISO 字符串，字典序即可比）。 */
    private static String windowWarn(Map<String, Object> sprint, String workDate) {
        String start = sprint.get("startDate") == null ? null : String.valueOf(sprint.get("startDate"));
        String end = sprint.get("endDate") == null ? null : String.valueOf(sprint.get("endDate"));
        boolean out = false;
        if (start != null && !start.isBlank() && workDate.compareTo(start) < 0) {
            out = true;
        }
        if (end != null && !end.isBlank() && workDate.compareTo(end) > 0) {
            out = true;
        }
        if (!out) {
            return null;
        }
        return "工时日期 " + workDate + " 超出迭代窗口（"
                + (start == null ? "—" : start) + " ~ " + (end == null ? "—" : end) + "），已登记，请确认";
    }

    private static Double hoursOf(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Map<String, Object> withWarn(Map<String, Object> row, String warn) {
        if (warn == null) {
            return row;
        }
        // row 里可能带 null 值字段（note/cardRef），HashMap 才吃 null；Map.of 会 NPE
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("row", row);
        out.put("warn", warn);
        return out;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }
}
