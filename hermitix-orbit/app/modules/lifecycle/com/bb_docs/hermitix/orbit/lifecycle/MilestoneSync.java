package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 里程碑整组同步（`PUT .../charters/{id}/milestones`）：前端行内编辑后整组提交，覆盖式落库。 */
public class MilestoneSync implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = Long.parseLong(ctx.request.pathVar("id"));
        if (ctx.db.one(ctx.sql("charter.get"), List.of(id, projectId)) == null) {
            return ctx.error(1004, "立项单不存在");
        }
        Map<String, Object> body = ctx.request.body();
        Object raw = body == null ? null : body.get("milestones");
        if (!(raw instanceof List)) {
            return ctx.error(1001, "缺少 milestones 数组");
        }
        ctx.db.execute(ctx.sql("milestone.deleteAll"), List.of(id));
        int sort = 0;
        for (Object item : (List<?>) raw) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> row = (Map<?, ?>) item;
            String name = row.get("name") == null ? null : String.valueOf(row.get("name"));
            if (name == null || name.isBlank()) {
                continue;
            }
            String status = row.get("status") == null ? "PENDING" : String.valueOf(row.get("status"));
            ctx.db.insert(ctx.sql("milestone.insert"), List.of(
                    id, name,
                    row.get("dueDate") == null ? null : String.valueOf(row.get("dueDate")),
                    status, sort,
                    row.get("note") == null ? null : String.valueOf(row.get("note"))));
            sort++;
        }
        return ctx.ok(ctx.db.list(ctx.sql("milestone.list"), List.of(id)));
    }
}
