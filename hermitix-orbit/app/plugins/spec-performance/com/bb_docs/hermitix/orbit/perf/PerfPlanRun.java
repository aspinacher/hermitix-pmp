package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行**场景编排**（`POST .../perf-plans/{id}/run`，需 `scenario:manage`）。
 *
 * <p><b>S-160</b>：编排按 `perf_orch_scene` 的顺序跑**引用的场景**；场景内再按序跑它的**脚本**——
 * 每个脚本一条 `perf_execution`（带该脚本的线程组配置），编排侧记一条 `perf_plan_run`。
 * 引擎 / 运行时 / 资源池 / 延时按**脚本 > 场景**就近解析（空则回落到脚本自身）。</p>
 */
public class PerfPlanRun implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long planId = ctx.pathId();

        Map<String, Object> plan = ctx.db.one(
                ctx.sql("spec-performance.plan.getIdName"),
                Arrays.asList(planId, projectId, workType));
        if (plan == null) {
            return ctx.error(1004, "编排不存在");
        }
        List<Map<String, Object>> scenes = ctx.db.list(
                ctx.sql("spec-performance.orchScene.scenesForRun"), Arrays.asList(planId));
        if (scenes.isEmpty()) {
            return ctx.error(1006, "编排里还没有场景");
        }

        // S-128 P1：并行组执行需多引擎并发（V2-1），未就位前**显式拒绝**（不静默串行）
        Map<String, Object> parallelRow = ctx.db.one(
                ctx.sql("spec-performance.orchScene.parallelCount"), Arrays.asList(planId));
        int parallelScenes = parallelRow == null || parallelRow.get("c") == null
                ? 0 : ((Number) parallelRow.get("c")).intValue();
        if (parallelScenes > 0) {
            return ctx.error(1001, "暂不支持「场景间并行」执行（待执行机多引擎并发，见 V2-1）——请把相关场景改为串行");
        }

        // S-142 P2：**场景内脚本并行**同样需多引擎并发（V2-1）——未就位前显式拒绝（同上一档）
        Map<String, Object> scriptParallelRow = ctx.db.one(
                ctx.sql("spec-performance.orchScene.scriptParallelCount"), Arrays.asList(planId));
        int scriptParallelScenes = scriptParallelRow == null || scriptParallelRow.get("c") == null
                ? 0 : ((Number) scriptParallelRow.get("c")).intValue();
        if (scriptParallelScenes > 0) {
            return ctx.error(1001, "暂不支持「场景内脚本并行」执行（待执行机多引擎并发，见 V2-1）——请把相关场景改为脚本串行");
        }

        Map<String, Object> body = ctx.request.body();
        Object triggerValue = body.get("triggerType");
        String triggerType = (triggerValue == null || triggerValue.toString().isEmpty()
                ? (plan.get("triggerType") == null ? "MANUAL" : plan.get("triggerType").toString())
                : triggerValue.toString().trim()).toUpperCase();
        String now = ctx.now();
        String username = ctx.user == null ? null : (String) ctx.user.get("username");
        String planName = plan.get("name") == null ? null : plan.get("name").toString();

        long[] runId = {0};
        int[] executions = {0};
        ctx.db.tx(() -> {
            runId[0] = ctx.db.insert(
                    ctx.sql("spec-performance.planRun.insert"),
                    Arrays.asList(planId, triggerType, username, now, now));
            // **按编排顺序**逐场景、场景内逐脚本登记执行
            for (Map<String, Object> scene : scenes) {
                String sceneEngine = PerfSupport.text(scene.get("engine"), null);
                String sceneRuntime = PerfSupport.text(scene.get("runtime"), null);
                Long scenePool = scene.get("poolId") instanceof Number
                        ? ((Number) scene.get("poolId")).longValue() : null;
                Integer sceneDelaySec = PerfSupport.asInt(scene.get("delaySec"));
                int baseDelay = sceneDelaySec == null ? 0 : sceneDelaySec;

                for (Map<String, Object> script : ctx.db.list(
                        ctx.sql("spec-performance.sceneScript.scriptsForRun"),
                        Arrays.asList(scene.get("sceneId")))) {
                    List<Map<String, Object>> units = ctx.db.list(
                            ctx.sql("spec-performance.planStepGroup.list"),
                            Arrays.asList(script.get("id")));
                    int totalUsers = 0;
                    int maxDuration = 0;
                    for (Map<String, Object> unit : units) {
                        totalUsers += ((Number) (unit.get("users") == null ? 0 : unit.get("users"))).intValue();
                        int duration = ((Number) (unit.get("durationSec") == null ? 0 : unit.get("durationSec"))).intValue();
                        if (duration > maxDuration) {
                            maxDuration = duration;
                        }
                    }
                    // S-133 P3 就近解析（S-160：档位＝**脚本 > 场景**；空则回落脚本自身引擎）
                    String engine = PerfSupport.text(script.get("engine"), sceneEngine);
                    String runtime = PerfSupport.text(script.get("runtime"), sceneRuntime);
                    // 先各自归一到 Long 再选：三元两支类型不同（long vs Long）会把 scenePool 拆箱 → scenePool 空即 NPE。
                    Long scriptPool = script.get("poolId") instanceof Number
                            ? ((Number) script.get("poolId")).longValue() : null;
                    Long pool = scriptPool == null ? scenePool : scriptPool;
                    Integer scriptDelaySec = PerfSupport.asInt(script.get("delaySec"));
                    int delay = baseDelay + (scriptDelaySec == null ? 0 : scriptDelaySec);

                    long executionId = ctx.db.insert(
                            ctx.sql("spec-performance.execution.insert"),
                            Arrays.asList(projectId, workType, script.get("scenarioId"), runId[0],
                                    engine, runtime, delay, pool, totalUsers,
                                    maxDuration > 0 ? maxDuration : null, "场景编排：" + planName, username, now, now));
                    for (Map<String, Object> unit : units) {
                        ctx.db.insert(
                                ctx.sql("spec-performance.executionGroup.insert"),
                                Arrays.asList(executionId, unit.get("groupName"), unit.get("users"),
                                        unit.get("rampUpSec"), unit.get("durationSec"), unit.get("mode"),
                                        unit.get("loops"), unit.get("delaySec"), unit.get("onError")));
                    }
                    ctx.db.insert(ctx.sql("spec-performance.executionOption.insert"),
                            Arrays.asList(executionId,
                                    ((Number) (script.get("parallel") == null ? 1 : script.get("parallel"))).intValue(),
                                    "CONTINUE"));
                    executions[0]++;
                }
            }
            ctx.db.execute(ctx.sql("spec-performance.plan.updateStatus"),
                    Arrays.asList("ACTIVE", now, planId));
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId[0]);
        result.put("executions", executions[0]);
        result.put("triggerType", triggerType);
        result.put("status", "PENDING");
        return ctx.ok(result);
    }
}
