package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 里程碑编辑 / 删除（`PUT|DELETE .../milestones/{id}`，需 `project:configure`）——软删除。 */
public class MilestoneItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("project-board.milestone.idExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "里程碑不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        String now = ctx.now();
        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("project-board.milestone.softDelete"), Arrays.asList(now, id));
            return ctx.ok(Map.of("deleted", true));
        }
        Map<String, Object> body = ctx.request.body();
        String name = MeetingList.text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "请给出里程碑名称");
        }
        ctx.db.execute(ctx.sql("project-board.milestone.update"),
                Arrays.asList(name, MilestoneList.statusOf(body.get("status")),
                        MeetingList.text(body.get("dueDate")), MeetingList.text(body.get("owner")),
                        MeetingList.text(body.get("description")), now, id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }
}
