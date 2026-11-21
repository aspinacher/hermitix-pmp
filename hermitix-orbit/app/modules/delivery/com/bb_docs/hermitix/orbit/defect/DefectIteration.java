package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 把若干缺陷**归入某项目迭代**（`POST .../defects/iteration`，需 `defect:manage`）。
 *
 * <p>请求体 `{defectIds: [1,2], iterationId: 3}`——批量；`iterationId` 为空表示**清除归属**。
 * 归属存 `defect.iteration_id`；迭代是内核表 `sys_project_iteration`。列表按迭代筛选见 {@link DefectList}。</p>
 */
public class DefectIteration implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        Long iterationId = asLong(body.get("iterationId"));
        if (iterationId != null && ctx.db.one(
                ctx.sql("defect.iteration.iterationExists"),
                Arrays.asList(iterationId, projectId)) == null) {
            return ctx.error(1004, "迭代不存在");
        }

        List<Long> ids = new ArrayList<>();
        Object raw = body.get("defectIds");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                Long id = asLong(item);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要设置的缺陷（defectIds）");
        }

        String now = ctx.now();
        int updated = 0;
        for (Long defectId : ids) {
            if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                    Arrays.asList(defectId, projectId, workType)) == null) {
                continue;
            }
            if (iterationId == null) {
                ctx.db.execute(ctx.sql("defect.iteration.clear"), Arrays.asList(now, defectId));
            } else {
                ctx.db.execute(ctx.sql("defect.iteration.set"),
                        Arrays.asList(iterationId, now, defectId));
            }
            updated++;
        }
        return ctx.ok(Map.of("updated", updated));
    }

    private static Long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.matches("-?\\d+") ? Long.parseLong(text) : null;
    }
}
