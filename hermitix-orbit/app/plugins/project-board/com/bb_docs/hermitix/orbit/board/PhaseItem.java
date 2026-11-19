package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **项目阶段**单项——详情 / 编辑 / 删除（`GET|PUT|DELETE .../phases/{id}`，需 `project:configure` 写）。
 *
 * <p>排序（{@code orderIndex}）也由编辑一并写入：前端阶段条支持拖动重排，
 * 故 PUT 里 {@code orderIndex} 必填（缺省按 0 处理，前端约定传全量 ordered ids）。</p>
 */
public class PhaseItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("project-board.phase.get"), Arrays.asList(id, projectId)) == null) {
            return ctx.error(1004, "阶段不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("DELETE".equals(method)) {
            return delete(ctx, projectId, id);
        }
        if ("PUT".equals(method)) {
            return update(ctx, projectId, id);
        }
        return ctx.ok(ctx.db.one(ctx.sql("project-board.phase.get"), Arrays.asList(id, projectId)));
    }

    private Object delete(ScriptContext ctx, long projectId, long id) {
        String now = ctx.now();
        // 软删同时把 name 追加 #deleted-<id>（唯一键 (project_id, name) 不含 is_deleted，
        // 不这么做的话删掉的阶段名永远占键，重建同名会撞 1005）。
        ctx.db.execute(ctx.sql("project-board.phase.delete"), Arrays.asList(now, id, projectId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", true);
        return ctx.ok(result);
    }

    private Object update(ScriptContext ctx, long projectId, long id) {
        Map<String, Object> body = ctx.request.body();
        String name = MeetingList.text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "请给出阶段名称");
        }
        // 同名判定要排除自己：不改名只改别的字段时，原名必然「已存在」。
        // existsName 是 count 查询恒有行，必须读 c > 0 才算命中。
        Map<String, Object> dup = ctx.db.one(ctx.sql("project-board.phase.get"), Arrays.asList(id, projectId));
        if (dup != null && !name.equals(dup.get("name"))) {
            Map<String, Object> clash = ctx.db.one(ctx.sql("project-board.phase.existsName"),
                    Arrays.asList(projectId, name));
            if (clash != null && ((Number) clash.get("c")).intValue() > 0) {
                return ctx.error(1005, "同名阶段已存在");
            }
        }
        String now = ctx.now();
        ctx.db.execute(ctx.sql("project-board.phase.update"), Arrays.asList(
                name,
                body.get("orderIndex") instanceof Number n ? n.intValue() : 0,
                PhaseSupport.statusOf(body.get("status")),
                MeetingList.text(body.get("plannedStart")), MeetingList.text(body.get("plannedEnd")),
                MeetingList.text(body.get("actualStart")), MeetingList.text(body.get("actualEnd")),
                MeetingList.text(body.get("owner")), MeetingList.text(body.get("note")),
                now, id, projectId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }
}
