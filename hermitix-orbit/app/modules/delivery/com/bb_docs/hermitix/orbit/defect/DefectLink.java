package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 关联对象（`POST .../defects/{id}/links`，需 `defect:manage`）：把一条**测试记录**或**测试用例**挂到缺陷上。
 *
 * <p>入参 `{refType, refId}`；`refType` 取 `PERF_EXECUTION` / `CASE`。重复关联是**幂等**的。</p>
 */
public class DefectLink implements ApiHandler {

    /** 允许关联的对象类型 */
    private static final List<String> REF_TYPES = List.of("PERF_EXECUTION", "CASE");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String refType = DefectSupport.text(body.get("refType"));
        Object refId = body.get("refId");
        if (refType == null || !REF_TYPES.contains(refType) || !(refId instanceof Number)) {
            return ctx.error(1001, "refType 只能是 PERF_EXECUTION / CASE，且需 refId");
        }
        long ref = ((Number) refId).longValue();

        // 幂等：已关联就直接返回
        if (ctx.db.one(ctx.sql("defect.link.exists"),
                Arrays.asList(id, refType, ref)) == null) {
            ctx.db.insert(ctx.sql("defect.link.insert"),
                    Arrays.asList(id, refType, ref));
        }
        return ctx.ok(Map.of("linked", true));
    }
}
