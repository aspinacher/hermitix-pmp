package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 场景级运行配置读取（`GET .../scenarios/{id}/run-config`，需 `scenario:view`）：资源池 / 自动停止 / 延迟时间。
 *
 * <p>资源池以**池 id**（`poolId`）引用，另带 `poolName` / `poolMode` 供界面显示；老的自由文本 `pool` 保留兼容。</p>
 */
public class ScenarioRunConfigGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.runExt.get"),
                Arrays.asList(scenarioId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pool", row == null ? null : row.get("pool"));
        // 资源池（新口径：按 pool_id 引用；老的自由文本 `pool` 保留兼容）
        Map<String, Object> ref = ctx.db.one(
                ctx.sql("spec-performance.poolRef.poolId"),
                java.util.Arrays.asList(scenarioId));
        Object poolId = ref == null ? null : ref.get("poolId");
        result.put("poolId", poolId);
        if (poolId != null) {
            Map<String, Object> pool = ctx.db.one(
                    ctx.sql("spec-performance.pool.nameMode"),
                    java.util.Arrays.asList(poolId));
            result.put("poolName", pool == null ? null : pool.get("name"));
            result.put("poolMode", pool == null ? null : pool.get("mode"));
        }
        result.put("autoStop", row != null && PerfSupport.truthy(row.get("autoStop"), false));
        result.put("delaySec", row == null ? null : row.get("delaySec"));
        return ctx.ok(result);
    }
}
