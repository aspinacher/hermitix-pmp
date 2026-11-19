package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 保存场景级运行配置（`PUT .../scenarios/{id}/run-config`，需 `scenario:manage`）：资源池 / 自动停止 / 延迟时间。
 *
 * <p>资源池给 `poolId` 就按 id 引用（空值 = 解引用）；老的自由文本 `pool` 一并保留。</p>
 */
public class ScenarioRunConfigSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> body = ctx.request.body();
        Object pool = PerfSupport.text(body.get("pool"), null);
        // 资源池引用（扩展表）：给 poolId 就写引用；给了空值 = 解掉引用（回到「任何执行机都能接」）
        if (body.containsKey("poolId")) {
            Long poolId = PerfSupport.asLong(body.get("poolId"));
            ctx.db.execute(ctx.sql("spec-performance.poolRef.deleteByScenario"),
                    Arrays.asList(scenarioId));
            if (poolId != null && poolId > 0) {
                boolean projectPool = ctx.db.one(ctx.sql("spec-performance.pool.idExists"),
                        Arrays.asList(poolId, projectId, workType)) != null;
                // 也允许绑**全局池**（平台级共享，任何项目都能用）
                boolean globalPool = !projectPool && ctx.db.one(ctx.sql("spec-performance.pool.globalIdExists"),
                        Arrays.asList(poolId)) != null;
                if (!projectPool && !globalPool) {
                    return ctx.error(1004, "资源池不存在");
                }
                ctx.db.insert(ctx.sql("spec-performance.poolRef.insert"),
                        Arrays.asList(scenarioId, poolId));
            }
        }
        int autoStop = PerfSupport.truthy(body.get("autoStop"), false) ? 1 : 0;
        Object delaySec = PerfSupport.asInt(body.get("delaySec"));

        int updated = ctx.db.execute(
                ctx.sql("spec-performance.runExt.update"),
                Arrays.asList(pool, autoStop, delaySec, scenarioId));
        if (updated == 0) {
            ctx.db.insert(
                    ctx.sql("spec-performance.runExt.insert"),
                    Arrays.asList(scenarioId, pool, autoStop, delaySec));
        }
        return ctx.ok(Map.of("saved", true));
    }
}
