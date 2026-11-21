package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 日程分类编辑 / 删除（`PUT` / `DELETE .../schedule-categories/{id}`，`schedule:manage`）。
 *
 * <p>`PUT` 更新名称 / 颜色 / 排序；`DELETE` 硬删分类，并把引用它的日程置回「未分类」（`category_id = null`）——
 * 分类是轻量字典，删掉不该连带删日程。</p>
 */
public class ScheduleCategoryItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long categoryId = ctx.pathId();

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("project-board.scheduleCategory.idExists"),
                Arrays.asList(categoryId, projectId, workType));
        if (existing == null) {
            return ctx.error(1004, "分类不存在");
        }

        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("project-board.schedule.clearCategory"),
                    Arrays.asList(categoryId));
            ctx.db.execute(ctx.sql("project-board.scheduleCategory.delete"), Arrays.asList(categoryId));
            return ctx.ok(Map.of("deleted", 1));
        }

        Map<String, Object> body = ctx.request.body();
        String name = MeetingList.text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "请给出分类名称");
        }
        Map<String, Object> duplicate = ctx.db.one(
                ctx.sql("project-board.scheduleCategory.idByNameExcl"),
                Arrays.asList(projectId, workType, name, categoryId));
        if (duplicate != null) {
            return ctx.error(1005, "分类已存在：" + name);
        }
        Integer orderIndex = BoardSupport.toIntOrNull(body.get("orderIndex"));
        ctx.db.execute(ctx.sql("project-board.scheduleCategory.update"),
                Arrays.asList(name, MeetingList.text(body.get("color")), orderIndex == null ? 0 : orderIndex,
                        ctx.now(), categoryId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", categoryId);
        return ctx.ok(result);
    }
}
