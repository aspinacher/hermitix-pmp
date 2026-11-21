package com.bb_docs.hermitix.orbit.daily;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工作汇报编辑 / 删除（`PUT` / `DELETE .../worklogs/{id}`，`daily:manage`）。
 *
 * <p>`PUT` 全量更新（`title` / `period` 必填）；`DELETE` 软删（`is_deleted = 1`）。</p>
 */
public class DailyItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("daily.item.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "汇报不存在");
        }

        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        String now = ctx.now();

        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("daily.item.softDelete"),
                    Arrays.asList(now, id));
            return ctx.ok(Map.of("deleted", 1));
        }

        Map<String, Object> body = ctx.request.body();
        String title = DailyList.text(body.get("title"));
        if (title == null) {
            return ctx.error(1001, "请给出标题");
        }
        String period = DailyList.text(body.get("period"));
        if (period == null) {
            return ctx.error(1001, "请给出周期");
        }
        ctx.db.execute(ctx.sql("daily.item.update"),
                Arrays.asList(DailyList.kindOf(body.get("kind")), period, title,
                        DailyList.text(body.get("done")), DailyList.text(body.get("plan")),
                        DailyList.text(body.get("risk")), DailyList.text(body.get("content")), now, id));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }
}
