package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 日程分类列表 / 新建（`GET` / `POST .../schedule-categories`，`board:view` / `schedule:manage`）。
 *
 * <p>分类是**项目级**（`project_id` + `work_type`）的一套（名称 + 颜色）：日程按它分类，
 * 日历按它筛选。同名唯一（`uk_pm_schedule_category`），重复即报错。</p>
 */
public class ScheduleCategoryList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String name = MeetingList.text(body.get("name"));
            if (name == null) {
                return ctx.error(1001, "请给出分类名称");
            }
            if (ctx.db.one(ctx.sql("project-board.scheduleCategory.idByName"),
                    Arrays.asList(projectId, workType, name)) != null) {
                return ctx.error(1005, "分类已存在：" + name);
            }
            String now = ctx.now();
            Integer orderIndex = BoardSupport.toIntOrNull(body.get("orderIndex"));
            long id = ctx.db.insert(
                    ctx.sql("project-board.scheduleCategory.insert"),
                    Arrays.asList(projectId, workType, name, MeetingList.text(body.get("color")),
                            orderIndex == null ? 0 : orderIndex, now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.scheduleCategory.list"),
                Arrays.asList(projectId, workType));
        if (rows.isEmpty()) {
            // 首读种默认分类（工作 / 个人 / 其他）：原平台级「纬度」的内置项并入「分类」，保证开箱有分类可选
            seedDefaults(ctx, projectId, workType);
            rows = ctx.db.list(ctx.sql("project-board.scheduleCategory.list"),
                    Arrays.asList(projectId, workType));
        }
        return ctx.ok(rows);
    }

    /** 种入默认分类（仅在工作空间还没有任何分类时调用）。 */
    private static void seedDefaults(ScriptContext ctx, long projectId, String workType) {
        String now = ctx.now();
        String[][] defaults = {{"工作", "blue", "0"}, {"个人", "green", "1"}, {"其他", "purple", "2"}};
        for (String[] item : defaults) {
            ctx.db.insert(ctx.sql("project-board.scheduleCategory.insert"),
                    Arrays.asList(projectId, workType, item[0], item[1], Integer.parseInt(item[2]), now, now));
        }
    }
}
