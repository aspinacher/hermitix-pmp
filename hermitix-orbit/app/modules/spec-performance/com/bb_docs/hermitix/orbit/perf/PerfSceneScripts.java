package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 场景内**脚本行**的写入（S-160）：**先清后插**（编辑时整体替换）——脚本、脚本内线程组一并替换。
 *
 * <p>与旧「编排内步骤」的区别：父是**场景**（`perf_plan_group.id`），不是编排——场景独立后，
 * 编排只**引用**场景（`perf_orch_scene`），不再拥有它们。</p>
 */
final class PerfSceneScripts {

    private PerfSceneScripts() {
    }

    static void replace(ScriptContext ctx, long sceneId, List<?> scripts) {
        ctx.db.execute(ctx.sql("spec-performance.planStepGroup.deleteByScene"), Arrays.asList(sceneId));
        ctx.db.execute(ctx.sql("spec-performance.sceneScript.deleteByScene"), Arrays.asList(sceneId));

        for (int index = 0; index < scripts.size(); index++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> script = (Map<String, Object>) scripts.get(index);
            long scenarioId = script.get("scenarioId") instanceof Number
                    ? ((Number) script.get("scenarioId")).longValue() : -1L;
            if (scenarioId <= 0) {
                continue;
            }
            boolean parallel = PerfSupport.truthy(script.get("parallel"), false);
            Integer waitSec = PerfSupport.asInt(script.get("waitSec"));
            Integer delaySec = PerfSupport.asInt(script.get("delaySec"));
            long stepId = ctx.db.insert(
                    ctx.sql("spec-performance.sceneScript.insert"),
                    Arrays.asList(index, scenarioId, sceneId,
                            PerfSupport.text(script.get("engine"), null),
                            PerfSupport.text(script.get("runtime"), null),
                            script.get("poolId") instanceof Number ? ((Number) script.get("poolId")).longValue() : null,
                            delaySec == null ? 0 : delaySec,
                            parallel ? 1 : 0, waitSec == null ? 0 : waitSec));

            List<?> units = script.get("groups") instanceof List ? (List<?>) script.get("groups") : List.of();
            for (int unitIndex = 0; unitIndex < units.size(); unitIndex++) {
                @SuppressWarnings("unchecked")
                Map<String, Object> unit = (Map<String, Object>) units.get(unitIndex);
                Object nameValue = unit.get("groupName") != null ? unit.get("groupName") : unit.get("name");
                Object modeValue = unit.get("mode");
                Object onErrorValue = unit.get("onError");
                Integer unitWait = PerfSupport.asInt(unit.get("waitSec"));
                ctx.db.insert(
                        ctx.sql("spec-performance.planStepGroup.insert"),
                        Arrays.asList(stepId, unitIndex, nameValue == null ? "线程组" : nameValue,
                                PerfSupport.text(unit.get("engine"), null),
                                PerfSupport.asInt(unit.get("users")),
                                (modeValue == null || modeValue.toString().isEmpty()
                                        ? "ITERATION" : modeValue.toString()).toUpperCase(),
                                PerfSupport.asInt(unit.get("loops")), PerfSupport.asInt(unit.get("durationSec")),
                                PerfSupport.asInt(unit.get("rampUpSec")), PerfSupport.asInt(unit.get("delaySec")),
                                unitWait == null ? 0 : unitWait,
                                (onErrorValue == null || onErrorValue.toString().isEmpty()
                                        ? "CONTINUE" : onErrorValue.toString()).toUpperCase()));
            }

            // S-133 P1：单元压力参数**写穿**到脚本（`perf_group_pressure`）——场景设计是唯一编辑处、脚本侧为单源。
            // 空单元不写（避免「无单元的脚本」把脚本已有配置清空）；同脚本多行 → 后写者胜。
            if (!units.isEmpty()) {
                ctx.db.execute(ctx.sql("spec-performance.groupPressure.delete"), Arrays.asList(scenarioId));
                for (Object rawUnit : units) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> unit = (Map<String, Object>) rawUnit;
                    Object unitName = unit.get("groupName") != null ? unit.get("groupName") : unit.get("name");
                    if (unitName == null || unitName.toString().trim().isEmpty()) {
                        continue;
                    }
                    Object unitMode = unit.get("mode");
                    Object unitError = unit.get("onError");
                    ctx.db.insert(ctx.sql("spec-performance.groupPressure.insert"),
                            Arrays.asList(scenarioId, unitName.toString().trim(),
                                    PerfSupport.asInt(unit.get("users")),
                                    (unitMode == null || unitMode.toString().isEmpty()
                                            ? "ITERATION" : unitMode.toString()).toUpperCase(),
                                    PerfSupport.asInt(unit.get("loops")), PerfSupport.asInt(unit.get("durationSec")),
                                    PerfSupport.asInt(unit.get("rampUpSec")), PerfSupport.asInt(unit.get("delaySec")),
                                    (unitError == null || unitError.toString().isEmpty()
                                            ? "CONTINUE" : unitError.toString()).toUpperCase(),
                                    ctx.now()));
                }
            }
        }
    }
}
