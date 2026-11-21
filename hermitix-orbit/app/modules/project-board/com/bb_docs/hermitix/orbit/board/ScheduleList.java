package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 日历日程列表 / 新建（`GET` / `POST .../schedules`，`board:view` / `schedule:manage`）。
 *
 * <p>日程是**项目级**（`project_id` + `work_type`）。`GET` 列出未删除的日程（可按 `categoryId` 筛选）；
 * `POST` 新建（`{title, categoryId, startDate, endDate, lunar, lunarMd, countdown, annual, note, color}`，
 * `title` / `startDate` 必填）。分类 = **项目级字典**（`/schedule-categories`，带 id + 名称 + 颜色），
 * 既当「分类」也当原先的「维度」——**两者已合并成一个字段 `category`**（原平台级「纬度」`scope` 已废弃）。</p>
 *
 * <p>`annual`（纪念日：按阳历月日每年重现）落在扩展表 {@code pm_schedule_ext}（建表只建不改，1:1 关联）；
 * 扩展表里遗留的 `scope` 列不再读写。</p>
 */
public class ScheduleList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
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
            String now = ctx.now();
            String creator = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
            long id = ctx.db.insert(
                    ctx.sql("project-board.schedule.insert"),
                    Arrays.asList(projectId, workType, title, BoardSupport.toLongOrNull(body.get("categoryId")),
                            startDate, MeetingList.text(body.get("endDate")), lunar ? 1 : 0,
                            lunar ? lunarMd : null, BoardSupport.toBool(body.get("countdown")) ? 1 : 0,
                            MeetingList.text(body.get("note")), MeetingList.text(body.get("color")), creator, now, now));
            saveExt(ctx, id, BoardSupport.toBool(body.get("annual")), now);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Object> params = new ArrayList<>(Arrays.asList(projectId, workType));
        String where = ctx.sql("project-board.schedule.listWhere");
        Long categoryId = BoardSupport.toLongOrNull(ctx.request.param("categoryId"));
        if (categoryId != null) {
            where += ctx.sql("project-board.schedule.listWhere.category");
            params.add(categoryId);
        }
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.schedule.list") + where + ctx.sql("project-board.schedule.listOrder"),
                params);
        return ctx.ok(rows);
    }

    /** 写入（或更新）日程的扩展维度（纪念日）。select-then-insert/update，避开各方言的 upsert 方言差异。 */
    static void saveExt(ScriptContext ctx, long scheduleId, boolean annual, String now) {
        boolean exists = ctx.db.one(ctx.sql("project-board.scheduleExt.get"), List.of(scheduleId)) != null;
        if (exists) {
            ctx.db.execute(ctx.sql("project-board.scheduleExt.update"),
                    Arrays.asList(annual ? 1 : 0, now, scheduleId));
        } else {
            ctx.db.insert(ctx.sql("project-board.scheduleExt.insert"),
                    Arrays.asList(scheduleId, annual ? 1 : 0, now));
        }
    }
}
