package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **批量删除**项目便签（`POST .../notes/batch-delete`，需 `todo:delete`）——软删。
 *
 * <p>请求体 `{ids: [1,2,3]}`。便签墙的「批量删除」原先前端逐条调单删接口；数量大时来回太多，
 * 这里一次批量软删（只删属于本工作空间的，别的忽略）。返回真正删掉的条数。</p>
 */
public class NoteBatchDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        List<Long> ids = new ArrayList<>();
        Object raw = ctx.request.body().get("ids");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof Number) {
                    ids.add(((Number) item).longValue());
                } else if (item != null && item.toString().matches("-?\\d+")) {
                    ids.add(Long.parseLong(item.toString()));
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要删除的便签（ids）");
        }
        String now = ctx.now();
        int deleted = 0;
        for (Long id : ids) {
            deleted += ctx.db.execute(ctx.sql("project-board.note.softDeleteGuarded"),
                    Arrays.asList(now, id, projectId, workType));
        }
        return ctx.ok(Map.of("deleted", deleted));
    }
}
