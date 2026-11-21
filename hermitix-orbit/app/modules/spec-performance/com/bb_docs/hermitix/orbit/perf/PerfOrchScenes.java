package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 编排对**场景**的引用写入（S-160）：**先清后插**（编辑时整体替换）。
 *
 * <p>`mode` / `waitSec` 是**位置属性**（与前一个场景串还是并行、等多久）——同一个场景进不同的编排，
 * 位置可以不同，故落在引用行（`perf_orch_scene`）上，而不是场景自身。</p>
 */
final class PerfOrchScenes {

    private PerfOrchScenes() {
    }

    static void replace(ScriptContext ctx, long planId, List<?> scenes) {
        ctx.db.execute(ctx.sql("spec-performance.orchScene.deleteByPlan"), Arrays.asList(planId));
        for (int index = 0; index < scenes.size(); index++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> scene = (Map<String, Object>) scenes.get(index);
            long sceneId = scene.get("sceneId") instanceof Number
                    ? ((Number) scene.get("sceneId")).longValue() : -1L;
            if (sceneId <= 0) {
                continue;
            }
            Object modeValue = scene.get("mode");
            String mode = (modeValue == null || modeValue.toString().isEmpty()
                    ? "SERIAL" : modeValue.toString().trim().toUpperCase(Locale.ROOT));
            if (!"PARALLEL".equals(mode)) {
                mode = "SERIAL";
            }
            Integer waitSec = PerfSupport.asInt(scene.get("waitSec"));
            ctx.db.insert(ctx.sql("spec-performance.orchScene.insert"),
                    Arrays.asList(planId, sceneId, index, mode, waitSec == null ? 0 : waitSec));
        }
    }
}
