package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 缺陷详情（`GET .../defects/{id}`，需 `defect:view`）——带出所属系统 / 项目 / 工作类型。 */
public class DefectDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return load(ctx, false);
    }

    /**
     * 详情查询：`allTypes=true` 时**忽略工作类型**（看整个项目的缺陷），由 {@link DefectProjectDetail} 复用
     * （那条路由带更高的 `defect:view:project` 权限）。
     */
    static Object load(ScriptContext ctx, boolean allTypes) {
        long projectId = ctx.requireProjectId();
        long id = ctx.pathId();

        List<Object> params = new ArrayList<>();
        params.add(id);
        params.add(projectId);
        String where = ctx.sql("defect.detail.where");
        if (!allTypes) {
            where = ctx.sql("defect.detail.whereType");
            params.add(ctx.requireWorkType());
        }
        Map<String, Object> row = ctx.db.one(
                ctx.sql("defect.detail.select") + where,
                params);
        if (row == null) {
            return ctx.error(1004, "缺陷不存在");
        }
        // 关联对象（测试记录 / 用例）
        row.put("links", DefectSupport.links(ctx, id));
        return ctx.ok(row);
    }
}
