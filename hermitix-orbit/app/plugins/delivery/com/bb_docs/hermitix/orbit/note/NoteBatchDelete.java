package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **批量删除**个人便签（`POST /api/v1/me/notes/batch-delete`，登录即可）——软删；他人便签删不动。
 *
 * <p>请求体 `{ids: [1,2,3]}`。个人便签墙的「批量删除」原先前端逐条调单删接口，这里一次批量。</p>
 */
public class NoteBatchDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();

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
            if (ctx.db.one(ctx.sql("note.exists"), Arrays.asList(id, userId)) == null) {
                continue;   // 不是本人的：忽略
            }
            // 幂等同 NoteDelete：insert ignore 由 SQL 方言保证
            ctx.db.insert(ctx.sql("note.deleted.insert"),
                    Arrays.asList(id, now));
            deleted++;
        }
        return ctx.ok(Map.of("deleted", deleted));
    }
}
