package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 归档 / 恢复卡片（`PATCH .../todos/{id}/archive`，需 `todo:archive`）。
 *
 * <p>入参 `{archived}`（缺省 true）。归档的卡片默认不出现在看板上，但数据仍在（可恢复）。</p>
 */
public class TodoArchive implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        Object archivedValue = body.get("archived");
        boolean archived = archivedValue == null || BoardSupport.toBool(archivedValue);

        int changed = ctx.db.execute(
                ctx.sql("project-board.todo.archive"),
                Arrays.asList(archived ? 1 : 0, ctx.now(), id, projectId, workType));
        if (changed == 0) {
            return ctx.error(1004, "卡片不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("archived", archived);
        return ctx.ok(result);
    }
}
