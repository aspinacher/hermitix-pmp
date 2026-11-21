package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 日历日程编辑 / 删除（`PUT` / `DELETE .../schedules/{id}`，`schedule:manage`）。
 *
 * <p>`PUT` 全量更新（`title` / `startDate` 必填；`lunar` 与 `lunarMd` 配套；`scope` 纬度、`annual` 纪念日
 * 落在扩展表 {@code pm_schedule_ext}）；`DELETE` 软删（`is_deleted = 1`）。</p>
 */
public class ScheduleItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scheduleId = ctx.pathId();

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("project-board.schedule.idExists"),
                Arrays.asList(scheduleId, projectId, workType));
        if (existing == null) {
            return ctx.error(1004, "日程不存在");
        }

        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        String now = ctx.now();

        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("project-board.schedule.softDelete"),
                    Arrays.asList(now, scheduleId));
            return ctx.ok(Map.of("deleted", 1));
        }

        Map<String, Object> body = ctx.request.body();
        String title = MeetingList.text(body.get("title"));
        if (title == null) {
            return ctx.error(1001, "请给出日程标题");
        }
        String startDate = MeetingList.text(body.get("startDate"));
        if (startDate == null) {
            return ctx.error(1001, "请给出日程日期");
        }
        boolean lunar = BoardSupport.toBool(body.get("lunar"));
        String lunarMd = MeetingList.text(body.get("lunarMd"));
        if (lunar && lunarMd == null) {
            return ctx.error(1001, "农历日程请给出农历月日（如 08-23）");
        }
        ctx.db.execute(ctx.sql("project-board.schedule.update"),
                Arrays.asList(title, BoardSupport.toLongOrNull(body.get("categoryId")), startDate,
                        MeetingList.text(body.get("endDate")), lunar ? 1 : 0, lunar ? lunarMd : null,
                        BoardSupport.toBool(body.get("countdown")) ? 1 : 0, MeetingList.text(body.get("note")),
                        MeetingList.text(body.get("color")), now, scheduleId));
        ScheduleList.saveExt(ctx, scheduleId, BoardSupport.toBool(body.get("annual")), now);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", scheduleId);
        return ctx.ok(result);
    }
}
