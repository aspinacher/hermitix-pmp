package com.bb_docs.hermitix.orbit.chaos;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 混沌**演练场景**（`POST/GET .../chaos-scenarios`，`chaos:view` 读，`chaos:manage` 写）——S-147 P1。
 *
 * <p>演练场景只做「定义」，不真注入：故障类型 + 目标 + 注入参数 + 稳态假设 + 爆炸半径。
 * 新建/保存时校验「故障类型在模板库里」「目标非空」「稳态假设必填」「爆炸半径 ≥1」。
 * dry-run（试注入）只校验「目标可达 + 参数合法 + 稳态可采」，不下发任何故障。</p>
 */
public class ChaosScenarioHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // 有路径 id 即「单条操作」——与 MockEnvPoolHandler 同一判据（看 pathVars，不看 URL 形状）
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            return hasId ? detail(ctx) : list(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return hasId ? update(ctx) : create(ctx);
    }

    /** 本项目 × 工作类型的演练场景清单（带目标数）。 */
    private Object list(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        return ctx.ok(ctx.db.list(ctx.sql("chaos.scenario.list"),
                Arrays.asList(projectId, workType)));
    }

    /** 场景详情：场景头 + 目标列表。 */
    private Object detail(ScriptContext ctx) {
        long scenarioId = ctx.pathId();
        Map<String, Object> scene = ctx.db.one(ctx.sql("chaos.scenario.get"), Arrays.asList(scenarioId));
        if (scene == null) {
            return ctx.error(1004, "演练场景不存在");
        }
        if (!sameProject(scene.get("projectId"), ctx.requireProjectId())
                || !ctx.requireWorkType().equals(String.valueOf(scene.get("workType")))) {
            return ctx.error(1003, "无权访问该演练场景");
        }
        scene.put("targets", ctx.db.list(ctx.sql("chaos.target.list"), Arrays.asList(scenarioId)));
        return ctx.ok(scene);
    }

    /**
     * 两个 id 是否指向同一项目。**按数值比，不按对象比**——JDBC 取回的 {@code bigint} 可能是
     * {@code Long}，SQLite 可能给 {@code Integer}，而 {@link ScriptContext#requireProjectId()} 是基本类型
     * {@code long}（自动装箱成 {@code Long}）；用 {@code Object.equals} 比会在「值相同类型不同」时误判越权。
     */
    private static boolean sameProject(Object stored, long current) {
        return stored instanceof Number && ((Number) stored).longValue() == current;
    }

    /** 新建：一次把场景头与目标都落下来。 */
    private Object create(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "演练场景名称不能为空");
        }
        if (countName(ctx, projectId, workType, name, 0) > 0) {
            return ctx.error(1005, "本项目下已有同名演练场景：" + name + "（换个名，或先删旧的）");
        }
        String faultType = text(body.get("faultType"));
        if (faultType == null || faultType.isEmpty()) {
            return ctx.error(1001, "故障类型不能为空");
        }
        // 故障类型必须在模板库里（模板库是数据化的，这里只做存在性校验）
        if (ctx.db.one(ctx.sql("chaos.faultTemplate.existsByType"), Arrays.asList(faultType)) == null) {
            return ctx.error(1001, "未知的故障类型：" + faultType + "，请先在故障模板库里登记");
        }
        String targetType = text(body.get("targetType"));
        if (targetType == null || targetType.isEmpty()) {
            return ctx.error(1001, "目标类型不能为空");
        }
        String targetIds = text(body.get("targetIds"));
        if (targetIds == null || targetIds.isEmpty()) {
            return ctx.error(1001, "目标不能为空");
        }
        String steadyState = text(body.get("steadyState"));
        if (steadyState == null || steadyState.isEmpty()) {
            return ctx.error(1001, "稳态假设不能为空（没有「什么叫正常」就没法判影响）");
        }
        Integer blastRadius = body.get("blastRadius") instanceof Number
                ? ((Number) body.get("blastRadius")).intValue() : 1;
        if (blastRadius < 1) {
            return ctx.error(1001, "爆炸半径必须 ≥ 1");
        }
        Boolean enabled = body.get("enabled") instanceof Boolean
                ? (Boolean) body.get("enabled") : true;
        String now = ctx.now();
        String username = ctx.user == null ? null : (String) ctx.user.get("username");
        long[] id = {0};
        ctx.db.tx(() -> {
            id[0] = ctx.db.insert(ctx.sql("chaos.scenario.insert"),
                    Arrays.asList(projectId, workType, name, text(body.get("description")),
                            faultType, targetType, targetIds,
                            text(body.get("injectParams")), steadyState, blastRadius,
                            enabled ? 1 : 0, username, now, now));
            replaceTargets(ctx, id[0], body.get("targets"));
            return null;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id[0]);
        return ctx.ok(result);
    }

    /** 整体替换：场景头属性 + 目标列表。 */
    private Object update(ScriptContext ctx) {
        long scenarioId = ctx.pathId();
        if (ctx.db.one(ctx.sql("chaos.scenario.exists"), Arrays.asList(scenarioId)) == null) {
            return ctx.error(1004, "演练场景不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "演练场景名称不能为空");
        }
        if (countName(ctx, ctx.requireProjectId(), ctx.requireWorkType(), name, scenarioId) > 0) {
            return ctx.error(1005, "本项目下已有同名演练场景：" + name + "（换个名，或先删旧的）");
        }
        String faultType = text(body.get("faultType"));
        if (faultType == null || faultType.isEmpty()) {
            return ctx.error(1001, "故障类型不能为空");
        }
        if (ctx.db.one(ctx.sql("chaos.faultTemplate.existsByType"), Arrays.asList(faultType)) == null) {
            return ctx.error(1001, "未知的故障类型：" + faultType);
        }
        String targetType = text(body.get("targetType"));
        if (targetType == null || targetType.isEmpty()) {
            return ctx.error(1001, "目标类型不能为空");
        }
        String targetIds = text(body.get("targetIds"));
        if (targetIds == null || targetIds.isEmpty()) {
            return ctx.error(1001, "目标不能为空");
        }
        String steadyState = text(body.get("steadyState"));
        if (steadyState == null || steadyState.isEmpty()) {
            return ctx.error(1001, "稳态假设不能为空");
        }
        Integer blastRadius = body.get("blastRadius") instanceof Number
                ? ((Number) body.get("blastRadius")).intValue() : 1;
        if (blastRadius < 1) {
            return ctx.error(1001, "爆炸半径必须 ≥ 1");
        }
        Boolean enabled = body.get("enabled") instanceof Boolean
                ? (Boolean) body.get("enabled") : true;
        String now = ctx.now();
        int[] updated = {0};
        ctx.db.tx(() -> {
            // 归属写进 WHERE（见 chaos.scenario.update）：改不到 = 不存在或不属于当前工作空间
            updated[0] = ctx.db.execute(ctx.sql("chaos.scenario.update"),
                    Arrays.asList(name, text(body.get("description")), faultType, targetType,
                            targetIds, text(body.get("injectParams")), steadyState, blastRadius,
                            enabled ? 1 : 0, now, scenarioId, ctx.requireProjectId(), ctx.requireWorkType()));
            replaceTargets(ctx, scenarioId, body.get("targets"));
            return null;
        });
        if (updated[0] == 0) {
            return ctx.error(1003, "无权访问该演练场景");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", scenarioId);
        return ctx.ok(result);
    }

    /** 删除：被排期/计划引用时禁删（与 S-156 回收站保持一致，见设计 §六.6）。 */
    private Object remove(ScriptContext ctx) {
        long scenarioId = ctx.pathId();
        if (ctx.db.one(ctx.sql("chaos.scenario.exists"), Arrays.asList(scenarioId)) == null) {
            return ctx.error(1004, "演练场景不存在");
        }
        // TODO 接 S-153/P3 排期引用校验：被计划引用时禁删，提示被哪些计划用
        int[] deleted = {0};
        ctx.db.tx(() -> {
            // 归属写进 WHERE（见 chaos.scenario.delete）：删不到 = 不属于当前工作空间
            deleted[0] = ctx.db.execute(ctx.sql("chaos.scenario.delete"),
                    Arrays.asList(ctx.now(), scenarioId, ctx.requireProjectId(), ctx.requireWorkType()));
            if (deleted[0] > 0) {
                replaceTargets(ctx, scenarioId, null);
            }
            return null;
        });
        if (deleted[0] == 0) {
            return ctx.error(1003, "无权访问该演练场景");
        }
        return ctx.ok(Map.of("deleted", true));
    }

    /** 替换场景的目标列表（先清后插）。 */
    private void replaceTargets(ScriptContext ctx, long scenarioId, Object targets) {
        ctx.db.execute(ctx.sql("chaos.target.deleteByScenario"), Arrays.asList(scenarioId));
        if (!(targets instanceof List)) {
            return;
        }
        List<?> list = (List<?>) targets;
        String now = ctx.now();
        for (int i = 0; i < list.size(); i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> t = (Map<String, Object>) list.get(i);
            String targetType = text(t.get("targetType"));
            if (targetType == null || targetType.isEmpty()) {
                continue;
            }
            Object targetId = t.get("targetId");
            if (targetId == null) {
                continue;
            }
            ctx.db.insert(ctx.sql("chaos.target.insert"),
                    Arrays.asList(scenarioId, targetType,
                            targetId instanceof Number ? ((Number) targetId).longValue()
                                    : Long.parseLong(targetId.toString()),
                            text(t.get("targetName")), now));
        }
    }

    /**
     * 同项目 × 工作类型内同名场景数（S-173）。`excludeId` 让编辑时排除自己，否则「只改名」会撞自己的行。
     */
    private static long countName(ScriptContext ctx, long projectId, String workType,
                                  String name, long excludeId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("chaos.scenario.countName"),
                Arrays.asList(projectId, workType, name, excludeId));
        return row == null || row.get("c") == null ? 0L : ((Number) row.get("c")).longValue();
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
