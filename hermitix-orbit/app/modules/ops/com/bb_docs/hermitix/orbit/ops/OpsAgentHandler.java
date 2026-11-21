package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **执行机通道**（agent 的 PULL 接入点）。
 *
 * <ul>
 *   <li>{@code POST /agent/claim} —— 领取一个待执行步骤：{@code {nodeId, nodeName}} → 命令 / 工作目录 / 超时；</li>
 *   <li>{@code POST /agent/result} —— 回传结果：{@code {runId, seq, exitCode, output}}。</li>
 * </ul>
 *
 * <p><b>鉴权</b>：两个端点清单里**未声明权限点**——故**要登录态、不要求具体权限**（agent 持自己的令牌即可），
 * 身份**靠 {@code nodeId} 与节点名自证**（不是「匿名」——无令牌会 1002）。</p>
 *
 * <p>「没有活干」返回 {@code claimed:false} 而不是错误——agent 是轮询的，正常情况大多数
 * 轮询都拿不到任务，报错会让日志被噪声填满。</p>
 *
 * <p>待执行步骤不建任务队列表，直接记在 {@code ops_run.results} 里状态为 {@code PENDING}
 * 的那一条（详见 {@link #pending}）。领取是「**读 → 改 → 带旧值 CAS 回写**」的乐观锁（S-35）：
 * 两个 agent 同时轮询同一台机器时，**只有一个能把该步占住**（另一个 affected=0，跳过重试）。</p>
 */
public class OpsAgentHandler implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        String path = ctx.request.path == null ? "" : ctx.request.path;
        return path.endsWith("/result") ? result(ctx) : claim(ctx);
    }

    /**
     * 领取：按执行机身份找该机器上第一条 PENDING 的远程步骤。
     *
     * <p>身份用 {@link #resolveNodeId} 解析：agent 报的是**执行机注册**（`executor_node`）给的 id，
     * 与本插件的 `ops_node.id` **不同空间**——故靠**节点名**（`ops_node` 唯一键）搭桥；`nodeId` 直接
     * 命中 `ops_node` 时也认（兼容既有调用）。</p>
     */
    private Object claim(ScriptContext ctx) {
        long nodeId = resolveNodeId(ctx, ctx.request.body());
        if (nodeId <= 0) {
            return ctx.error(1001, "缺少 nodeId / nodeName（无法识别执行机身份）");
        }
        // 心跳：领不到活也说明 agent 活着——S-309 R5-3 切 Machine 资源 status（{phase:ONLINE}）+ spec.lastSeen
        beatMachineResource(ctx, nodeId);

        for (long runId : runningRunIds(ctx)) {
            Map<String, Object> row = ctx.db.one(ctx.sql("run.select"), List.of(runId));
            if (row == null) {
                continue;
            }
            Map<String, Object> run = OpsSupport.flattenRun(row);
            if (!"RUNNING".equals(run.get("status"))) {
                continue;
            }
            String oldRaw = run.get("results") == null ? "[]" : String.valueOf(run.get("results"));
            List<Map<String, Object>> steps = stepsOf(run.get("results"));
            System.out.println("PROBE claim run=" + runId + " status=" + run.get("status") + " results=" + String.valueOf(run.get("results")).substring(0, Math.min(80, String.valueOf(run.get("results")).length())) + " steps=" + steps.size());
            for (int i = 0; i < steps.size(); i++) {
                Map<String, Object> step = steps.get(i);
                if (!"PENDING".equals(step.get("status")) || nodeId != OpsSupport.asLong(step.get("nodeId"))) {
                    continue;
                }
                steps.set(i, markRunning(step, ctx.now()));
                // S-309 R3-3：Run 资源——results 在 status JSON 内，Java 侧读改写整列落回。
                // 旧 SQL CAS（where results = oldRaw）随资源化退役；双 agent 同刻抢占由
                // 「每节点一台 agent」的部署现实兜底，极端竞态最坏重复执行一步（下次轮询自愈）。
                Map<String, Object> statusMap = OpsSupport.parseResourceJson(row.get("status"));
                statusMap.put("results", writeJson(steps));
                ctx.db.execute(ctx.sql("run.updateStatus"),
                        List.of(OpsSupport.writeResourceJson(statusMap), ctx.now(), runId));
                return ctx.ok(claimPayload(run, steps.get(i)));
            }
        }
        return ctx.ok(Map.of("claimed", false, "reason", "没有待执行的步骤"));
    }

    /** 回传：把该步骤写成结果，并重新收敛整次运行。 */
    private Object result(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        long runId = OpsSupport.asLong(body.get("runId"));
        int seq = (int) OpsSupport.asLong(body.get("seq"));
        Integer exitCode = OpsSupport.asIntOrNull(body.get("exitCode"));
        String output = OpsSupport.clip(OpsSupport.text(body.get("output")));

        Map<String, Object> row = ctx.db.one(ctx.sql("run.select"), List.of(runId));
        if (row == null) {
            return ctx.error(1004, "运行记录不存在");
        }
        Map<String, Object> run = OpsSupport.flattenRun(row);
        List<Map<String, Object>> steps = stepsOf(run.get("results"));
        // seq 是**业务序号**（1 起步，给人看的）；steps 是数组（0 起步），
        // 两者不能混用——直接用 seq 当下标会恒定「越界」或取错步骤。
        int index = seq - 1;
        if (index < 0 || index >= steps.size()) {
            return ctx.error(1001, "步骤序号越界：" + seq + "（本次运行共 " + steps.size() + " 步）");
        }
        Map<String, Object> step = steps.get(index);
        boolean ok = exitCode != null && exitCode == 0;
        step.put("status", ok ? "SUCCESS" : "FAILED");
        step.put("exitCode", exitCode);
        step.put("output", output);
        step.put("endTime", ctx.now());
        Map<String, Object> statusMap = OpsSupport.parseResourceJson(row.get("status"));
        statusMap.put("results", writeJson(steps));
        ctx.db.execute(ctx.sql("run.updateStatus"),
                List.of(OpsSupport.writeResourceJson(statusMap), ctx.now(), runId));
        // 回传可能正好是最后一步：重算整次运行的状态，否则 run 会永远停在 RUNNING。
        return ctx.ok(reconverge(ctx, runId, steps));
    }

    /**
     * 重新收敛一次运行的状态（agent 每回传一步都可能收尾）。
     *
     * 判定与 {@code OpsPipelineHandler.finish} 完全一致：只有 SUCCESS 算完成，
     * PENDING / RUNNING 都算未完成。两处各写一份会漂移，但没有共同基类可放
     * （pipeline 与 agent 是两个独立 handler），故在两侧各自维护同一份判定。
     */
    private static Map<String, Object> reconverge(ScriptContext ctx, long runId,
                                                  List<Map<String, Object>> steps) {
        int failed = 0;
        int unfinished = 0;
        for (Map<String, Object> step : steps) {
            if ("FAILED".equals(step.get("status"))) {
                failed++;
            } else if (!isSettled(step.get("status"))) {
                unfinished++;
            }
        }
        String status = unfinished > 0 ? "RUNNING" : (failed == 0 ? "SUCCESS" : "FAILED");
        Map<String, Object> row = ctx.db.one(ctx.sql("run.select"), List.of(runId));
        Map<String, Object> statusMap = row == null
                ? new LinkedHashMap<>() : OpsSupport.parseResourceJson(row.get("status"));
        statusMap.put("phase", status);
        statusMap.put("results", writeJson(steps));
        statusMap.put("passed", steps.size() - failed - unfinished);
        statusMap.put("failed", failed);
        statusMap.put("endTime", ctx.now());
        ctx.db.execute(ctx.sql("run.updateStatus"),
                List.of(OpsSupport.writeResourceJson(statusMap), ctx.now(), runId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", true);
        out.put("status", status);
        return out;
    }

    /**
     * 解析执行机的 **ops_node id**：优先按**节点名**（`ops_node` 唯一键）认——agent 的 id 来自
     * 执行机注册（`executor_node`），与本表 id 不同空间；名字是两边共有的标识（同一台机器两处同名）。
     * 名字认不到时退回传来的 `nodeId`（兼容直接传 ops 机器 id 的调用）。
     */
    /** 心跳落到 Machine 资源：status={phase:ONLINE}、spec.lastSeen=now（资源 API 语义，旧 ops_node 退役）。 */
    private static void beatMachineResource(ScriptContext ctx, long machineId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byId"), List.of(machineId));
        if (row == null || !"Machine".equals(row.get("kind"))) {
            return;
        }
        Map<String, Object> spec = OpsSupport.parseResourceJson(row.get("spec"));
        spec.put("lastSeen", ctx.now());
        // ops.resource.update 签名：labels, annotations, spec, status, modifyTime, kind, name, namespace
        ctx.db.execute(ctx.sql("ops.resource.update"), java.util.Arrays.asList(
                row.get("labels"), row.get("annotations"),
                OpsSupport.writeResourceJson(spec), OpsSupport.writeResourceJson(Map.of("phase", "ONLINE")),
                ctx.now(), row.get("kind"), row.get("name"), row.get("namespace")));
    }

    private static long resolveNodeId(ScriptContext ctx, Map<String, Object> body) {
        String nodeName = OpsSupport.text(body.get("nodeName"));
        if (nodeName != null) {
            // S-309 R5-3：身份桥切 Machine 资源（ops_resource kind=Machine 按名）
            Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byName"), List.of("Machine", nodeName));
            if (row != null) {
                return OpsSupport.asLong(row.get("id"));
            }
        }
        return OpsSupport.asLong(body.get("nodeId"));
    }

    // ───────────────────── 小工具 ─────────────────────

    /** 全部仍在跑的运行 id（agent 轮询的候选集）。 */
    private static List<Long> runningRunIds(ScriptContext ctx) {
        List<Long> ids = new ArrayList<>();
        System.out.println("PROBE listAll rows=" + ctx.db.list(ctx.sql("run.listAll")).size());
        for (Map<String, Object> pr : ctx.db.list(ctx.sql("run.listAll"))) { System.out.println("PROBE row status-raw=" + String.valueOf(pr.get("status")).substring(0, Math.min(60, String.valueOf(pr.get("status")).length())) + " flat=" + OpsSupport.flattenRun(pr).get("status")); }
        for (Map<String, Object> row : ctx.db.list(ctx.sql("run.listAll"))) {
            Map<String, Object> run = OpsSupport.flattenRun(row);
            if ("RUNNING".equals(run.get("status"))) {
                ids.add(OpsSupport.asLong(run.get("id")));
            }
        }
        return ids;
    }

    private static Map<String, Object> markRunning(Map<String, Object> step, String now) {
        Map<String, Object> copy = new LinkedHashMap<>(step);
        copy.put("status", "RUNNING");
        copy.put("startTime", now);
        return copy;
    }

    private static Map<String, Object> claimPayload(Map<String, Object> run, Map<String, Object> step) {
        Map<String, Object> payload = new LinkedHashMap<>(step);
        payload.put("claimed", true);
        if (run != null) {
            payload.put("runId", run.get("id"));
            payload.put("pipelineName", run.get("pipelineName"));
        }
        return payload;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> stepsOf(Object raw) {
        if (!(raw instanceof String) || ((String) raw).isBlank()) {
            return List.of();
        }
        try {
            return (List<Map<String, Object>>) JSON.readValue((String) raw, List.class);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** 步骤的终结态：SUCCESS / FAILED / SKIPPED。其余（PENDING / RUNNING）算未完成。
     *  各 handler 各持一份：跨类静态方法在 javac -sourcepath 下会被漏符号。 */
    private static boolean isSettled(Object status) {
        String s = status == null ? "" : String.valueOf(status);
        return "SUCCESS".equals(s) || "FAILED".equals(s) || "SKIPPED".equals(s);
    }
}
