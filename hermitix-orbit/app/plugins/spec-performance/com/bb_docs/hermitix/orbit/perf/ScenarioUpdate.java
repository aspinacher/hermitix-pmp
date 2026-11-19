package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 更新场景（`PUT .../scenarios/{id}`，需 `scenario:manage`）——整体替换。 */
public class ScenarioUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "记录不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "名称不能为空");
        }

        // S-149：改名后仍要**项目 × 类型内唯一**（排除自己；软删行已改名，不占名）
        if (ctx.db.one(ctx.sql("spec-performance.scenario.idByNameExcl"),
                Arrays.asList(projectId, workType, name.trim(), id)) != null) {
            return ctx.error(1005, "同名脚本已存在");
        }

        // engine：body 没给就**保持原值**（别把 k6 场景改回 jmeter）
        Map<String, Object> existing = ctx.db.one(
                ctx.sql("spec-performance.scenario.get"), Arrays.asList(id));
        String engine = PerfSupport.text(body.get("engine"),
                existing == null ? "jmeter" : PerfSupport.text(existing.get("engine"), "jmeter"));

        List<Object> params = new ArrayList<>();
        // 与查重口径一致：**存 trim 后的名**（否则「 a」与「a」在唯一键下是两行、查重又拦）
        params.add(name.trim());
        params.add(body.get("description"));
        params.add(engine);
        params.add(body.get("scriptPath"));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("spec-performance.scenario.update"),
                params);
        return ctx.ok(Map.of("id", id));
    }
}
