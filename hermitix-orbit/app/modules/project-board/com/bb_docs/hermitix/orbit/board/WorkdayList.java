package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作日设置列表 / 保存（`GET` / `POST .../workdays`，`board:view` / `schedule:manage`）。
 *
 * <p>工作日覆盖是**平台级**的（不按项目分——法定节假日是全国一致的）：`kind = REST`（休息日，如法定节假日）/
 * `WORKDAY`（工作日，如调休补班）。日历按它标「休 / 班」；没有覆盖的日期按默认规则（周一~周五工作日）。
 * `GET` 可按 `?year=YYYY` 只取某年。</p>
 */
public class WorkdayList implements ApiHandler {

    private static final List<String> KINDS = List.of("WORKDAY", "REST");

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String date = MeetingList.text(body.get("date"));
            if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return ctx.error(1001, "请给出日期（YYYY-MM-DD）");
            }
            String kind = MeetingList.text(body.get("kind"));
            if (kind == null || !KINDS.contains(kind.toUpperCase())) {
                return ctx.error(1001, "kind 只能是 WORKDAY 或 REST");
            }
            kind = kind.toUpperCase();
            String name = MeetingList.text(body.get("name"));
            String now = ctx.now();
            if (ctx.db.one(ctx.sql("project-board.workday.getByDate"), Arrays.asList(date)) != null) {
                ctx.db.execute(ctx.sql("project-board.workday.update"),
                        Arrays.asList(kind, name, now, date));
            } else {
                ctx.db.insert(ctx.sql("project-board.workday.insert"),
                        Arrays.asList(date, kind, name, now));
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("date", date);
            result.put("kind", kind);
            return ctx.ok(result);
        }

        List<Object> params = new ArrayList<>();
        String where = "";
        String year = MeetingList.text(ctx.request.param("year"));
        if (year != null) {
            where = ctx.sql("project-board.workday.listWhere");
            params.add(year + "-%");
        }
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.workday.list") + where + ctx.sql("project-board.workday.listOrder"),
                params);
        return ctx.ok(rows);
    }
}
