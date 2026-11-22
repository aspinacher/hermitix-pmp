package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 迭代进度聚合（LC-05，设计册 06）：只读接口，一个 handler 按 method 分派。
 *
 * <p>路由（module.json）：GET .../sprints/{id}/progress。</p>
 *
 * <p>口径（设计册 §二）：工时汇总（SUM 聚合）+ 登记条数 + 去重人数本阶段全量给出；
 * **任务完成率**部分（card_ref 关联看板卡片）本阶段只回 {@code cardLinks} 计数
 * （lc_timesheet 里 card_ref 非空的去重数）——卡片状态在 project-board 域，
 * 跨域聚合后续接入（见 handle 内 TODO）。</p>
 */
public class SprintProgressHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        if (!"GET".equals(method)) {
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long sprintId = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> sprint = ctx.db.one(ctx.sql("sprint.get"), List.of(sprintId, projectId));
        if (sprint == null) {
            return ctx.error(1004, "迭代不存在");
        }
        Map<String, Object> sum = ctx.db.one(ctx.sql("timesheet.sum"), List.of(sprintId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("timesheetHours", sum.get("hoursTotal") == null ? 0.0 : ((Number) sum.get("hoursTotal")).doubleValue());
        out.put("entries", asLong(sum.get("entries")));
        out.put("members", asLong(sum.get("members")));
        // card_ref 非空的去重数：本阶段任务挂接的唯一可聚合计数
        out.put("cardLinks", asLong(sum.get("cardLinks")));
        // TODO(LC-05 后续)：任务完成率 = card_ref 关联 project-board 看板卡片的完成态聚合——
        // 卡片状态在 project-board 域（跨域聚合），本阶段只回 cardLinks 计数，完成率后续接入。
        return ctx.ok(out);
    }

    private static long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }
}
