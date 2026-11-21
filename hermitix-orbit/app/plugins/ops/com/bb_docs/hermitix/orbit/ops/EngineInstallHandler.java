package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * **EngineInstall 声明式装机控制器**（S-309 R4，42 册）——「一切皆资源」的第二个控制器。
 *
 * <p>K8s 控制器协调模式（42 册 §三）：用户只声明**期望**（这台机器装哪个引擎的哪个版本，
 * spec），本控制器比对**观测**（status.phase / observedVersion），有差异就生成一条 ops 编排
 * （REMOTE：curl 匿名令牌下载 → 按扩展名解包 → 校验目录）把实际推向期望——**复用 R3 的
 * Pipeline/Run 链路与 S-158 P2 内置动作，零新表、零新下发通道、平台不中转字节**。</p>
 *
 * <p>端点（M1 后端）：POST /api/v1/engine-installs 建声明并立即调谐；
 * POST .../{id}/reconcile 手动调谐；DELETE .../{id} 生成卸载编排（fire-and-forget）并删声明行；
 * GET .../deployments 按目标机分组聚合已装/在装清单。定时兜底：EngineInstallScheduler 每 60s
 * 扫 Pending/Failed/Installing 声明逐条调谐——Installing 的读 run 终态收敛，声明永不丢。</p>
 */
public class EngineInstallHandler implements ApiHandler {

    private static final String KIND = "EngineInstall";
    private static final String DEPLOY_CODE = "engine.deploy";
    private static final String UNINSTALL_CODE = "engine.uninstall";

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.endsWith("/deployments")) {
            return deployments(ctx);
        }
        if ("POST".equals(method) && path.contains("/reconcile")) {
            long id = ctx.pathId("id");
            Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byId"), List.of(id));
            if (row == null) {
                return ctx.error(1004, KIND + "/" + id + " 不存在");
            }
            return ctx.ok(reconcile(ctx, row, ctx.now()));
        }
        if ("DELETE".equals(method)) {
            return remove(ctx, ctx.pathId("id"));
        }
        if ("POST".equals(method)) {
            return create(ctx);
        }
        return ctx.error(405, "方法不支持");
    }

    private Object create(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String engineCode = OpsSupport.text(body.get("engineCode"));
        String version = OpsSupport.text(body.get("version"));
        String packToken = OpsSupport.text(body.get("packToken"));
        String packFilename = OpsSupport.text(body.get("packFilename"));
        String targetNode = OpsSupport.text(body.get("targetNode"));
        String baseDir = OpsSupport.text(body.get("baseDir"));
        if (engineCode == null || version == null || packToken == null
                || packFilename == null || targetNode == null || baseDir == null) {
            return ctx.error(1001, "缺少必填字段（engineCode/version/packToken/packFilename/targetNode/baseDir）");
        }
        String name = "install-" + engineCode + "-" + version + "-" + targetNode;
        if (ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(KIND, name)) != null) {
            return ctx.error(1005, "同名装机声明已存在：" + name);
        }
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("engineCode", engineCode);
        spec.put("version", version);
        spec.put("packToken", packToken);
        spec.put("packFilename", packFilename);
        spec.put("targetNode", targetNode);
        spec.put("baseDir", baseDir);
        Map<String, Object> labels = new LinkedHashMap<>();
        labels.put("engine", engineCode);
        labels.put("node", targetNode);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "Pending");
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("ops.resource.insert"), Arrays.asList(
                KIND, name, "default",
                OpsSupport.writeResourceJson(labels), null,
                OpsSupport.writeResourceJson(spec), OpsSupport.writeResourceJson(status),
                ctx.user == null ? null : ctx.user.get("username"), now, now));
        Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byId"), List.of(id));
        return ctx.ok(reconcile(ctx, row, now));
    }

    /**
     * 调谐一次（幂等重入：新建/手动/定时兜底三方共用同一入口）。
     * 三分支：已装且版本一致 → 幂等返回；Installing → 读 run 终态收敛；其余 → 生成编排并跑。
     */
    static Map<String, Object> reconcile(ScriptContext ctx, Map<String, Object> row, String now) {
        String name = String.valueOf(row.get("name"));
        Map<String, Object> spec = OpsSupport.parseResourceJson(row.get("spec"));
        Map<String, Object> status = OpsSupport.parseResourceJson(row.get("status"));
        String phase = String.valueOf(status.get("phase"));
        String version = String.valueOf(spec.get("version"));

        // ① 幂等：已装且观测版本==期望版本
        if ("Installed".equals(phase) && version.equals(String.valueOf(status.get("observedVersion")))) {
            return project(row, status);
        }

        // ② Installing → 读最近一次 run 的终态收敛
        if ("Installing".equals(phase)) {
            long runId = OpsSupport.asLong(status.get("runId"));
            if (runId > 0) {
                Map<String, Object> run = ctx.db.one(ctx.sql("run.select"), List.of(runId));
                String runPhase = run == null ? null
                        : String.valueOf(OpsSupport.parseResourceJson(run.get("status")).get("phase"));
                if ("SUCCESS".equals(runPhase)) {
                    status.put("phase", "Installed");
                    status.put("observedVersion", version);
                    status.put("reconciledAt", now);
                    touch(ctx, name, status, now);
                    return project(row, status);
                }
                if ("FAILED".equals(runPhase)) {
                    status.put("phase", "Failed");
                    status.put("lastError", "装机编排失败，runId=" + runId);
                    status.put("reconciledAt", now);
                    touch(ctx, name, status, now);
                    return project(row, status);
                }
                // 孤儿自愈：run 长时间无终态（目标节点已被删重建/agent 永不领取）——
                // 超过 15 分钟视为死锁，置 Failed 让下一轮按新目标重试（42 册 §4.2 幂等重入的边界）。
                String mt = String.valueOf(run.get("modifyTime"));
                if (isStale(mt, now)) {
                    status.put("phase", "Failed");
                    status.put("lastError", "装机编排超时（孤儿 run=" + runId + "），将重试");
                    status.put("reconciledAt", now);
                    touch(ctx, name, status, now);
                    return project(row, status);
                }
                return project(row, status);   // 还在跑：保持 Installing
            }
        }

        // ③ Pending / Failed / 无 runId → 生成「引擎部署」编排并跑
        Map<String, Object> runOut = launch(ctx, spec, DEPLOY_CODE, now);
        if (runOut.containsKey("error")) {
            status.put("phase", "Failed");
            status.put("lastError", String.valueOf(runOut.get("error")));
            status.put("reconciledAt", now);
            touch(ctx, name, status, now);
            return project(row, status);
        }
        status.put("phase", "Installing");
        status.put("runId", runOut.get("runId"));
        status.put("reconciledAt", now);
        touch(ctx, name, status, now);
        return project(row, status);
    }

    /** launch：找内置动作 + 目标机，生成单步 REMOTE 编排并提交运行。返回 {runId} 或 {error}。 */
    private static Map<String, Object> launch(ScriptContext ctx, Map<String, Object> spec,
                                              String actionCode, String now) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (findActionByCode(ctx, actionCode) == null) {
            // 全新库上用户可能从未打开过动作库页——种子链未跑。此处触发一次再找（幂等）。
            // 调度上下文无 request（OpsActionHandler.handle 读 method 会 NPE）——fork 一个合成 GET。
            new OpsActionHandler().handle(fork(ctx, "GET", "/api/v1/ops/actions", null, null, null));
        }
        Map<String, Object> action = findActionByCode(ctx, actionCode);
        if (action == null) {
            out.put("error", "内置动作不存在：" + actionCode);
            return out;
        }
        long actionId = OpsSupport.asLong(action.get("id"));
        // S-309 R5-3：目标机 = Machine 资源（ops_node 退役）
        Map<String, Object> node = ctx.db.one(ctx.sql("ops.resource.byName"),
                List.of("Machine", String.valueOf(spec.get("targetNode"))));
        if (node == null) {
            out.put("error", "目标机不存在：" + spec.get("targetNode"));
            return out;
        }
        long nodeId = OpsSupport.asLong(node.get("id"));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("token", String.valueOf(spec.get("packToken")));
        params.put("packFilename", String.valueOf(spec.get("packFilename")));
        params.put("version", String.valueOf(spec.get("version")));
        params.put("baseDir", String.valueOf(spec.get("baseDir")));
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("seq", 1);
        step.put("actionId", actionId);
        step.put("nodeId", nodeId);
        step.put("timeoutSec", 900);
        step.put("params", params);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "install-" + spec.get("engineCode") + "-" + spec.get("version") + ("engine.uninstall".equals(actionCode) ? "-uninstall" : "") + "-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("steps", List.of(step));

        ScriptContext pipeCtx = fork(ctx, "POST", "/api/v1/ops/pipelines", body, null, null);
        Map<String, Object> created = envelope(new OpsPipelineHandler().handle(pipeCtx));
        if (created == null || !created.containsKey("id")) {
            out.put("error", "编排创建失败");
            return out;
        }
        long pipelineId = OpsSupport.asLong(created.get("id"));
        ScriptContext runCtx = fork(ctx, "POST", "/api/v1/ops/pipelines/" + pipelineId + "/run",
                new LinkedHashMap<>(), "id", pipelineId);
        Map<String, Object> runEnv = envelope(new OpsPipelineHandler().handle(runCtx));
        if (runEnv == null || !runEnv.containsKey("runId")) {
            out.put("error", "运行提交失败");
            return out;
        }
        out.put("runId", OpsSupport.asLong(runEnv.get("runId")));
        return out;
    }

    // ── DELETE：卸载编排（fire-and-forget）+ 删声明行 ───────────────────

    private Object remove(ScriptContext ctx, long id) {
        Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byId"), List.of(id));
        if (row == null) {
            return ctx.error(1004, KIND + "/" + id + " 不存在");
        }
        Map<String, Object> spec = OpsSupport.parseResourceJson(row.get("spec"));
        // 卸载编排 fire-and-forget：结果在 runs 可查；M1 不阻塞等终态（简化，42 册 §七.3）
        Map<String, Object> un = launch(ctx, spec, UNINSTALL_CODE, ctx.now());
        String namespace = OpsSupport.nonEmpty(row.get("namespace"), "default");
        ctx.db.execute(ctx.sql("ops.resource.delete"),
                Arrays.asList(KIND, String.valueOf(row.get("name")), namespace));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deleted", true);
        out.put("uninstallRunId", un.get("runId"));
        out.put("uninstallError", un.get("error"));
        return ctx.ok(out);
    }

    // ── deployments：按目标机分组聚合 ───────────────────────────────────

    private Object deployments(ScriptContext ctx) {
        List<Map<String, Object>> installs = ctx.db.list(ctx.sql("ops.resource.byKind"), List.of(KIND));
        Map<String, List<Map<String, Object>>> byNode = new LinkedHashMap<>();
        for (Map<String, Object> row : installs) {
            Map<String, Object> spec = OpsSupport.parseResourceJson(row.get("spec"));
            Map<String, Object> status = OpsSupport.parseResourceJson(row.get("status"));
            String node = String.valueOf(spec.get("targetNode"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("engineCode", spec.get("engineCode"));
            item.put("version", spec.get("version"));
            item.put("phase", status.get("phase"));
            byNode.computeIfAbsent(node, k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : byNode.entrySet()) {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("node", e.getKey());
            group.put("installs", e.getValue());
            out.add(group);
        }
        return ctx.ok(out);
    }

    /** run 是否已卡死：modifyTime 距 now 超过 15 分钟（解析失败按未超时，保守）。 */
    static boolean isStale(String modifyTime, String now) {
        try {
            java.time.LocalDateTime t = java.time.LocalDateTime.parse(modifyTime.replace(' ', 'T').substring(0, 19));
            java.time.LocalDateTime n = java.time.LocalDateTime.parse(now.replace(' ', 'T').substring(0, 19));
            return java.time.Duration.between(t, n).toMinutes() >= 15;
        } catch (Exception e) {
            return false;
        }
    }

    // ── 小工具 ──────────────────────────────────────────────────────────

    private static void touch(ScriptContext ctx, String name, Map<String, Object> status, String now) {
        ctx.db.execute(ctx.sql("ops.resource.touch"),
                Arrays.asList(OpsSupport.writeResourceJson(status), now, KIND, name));
    }

    /** 声明行 + 最新 status 的投影（响应形状）。 */
    private static Map<String, Object> project(Map<String, Object> row, Map<String, Object> status) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("name", row.get("name"));
        out.put("kind", row.get("kind"));
        out.put("spec", OpsSupport.parseResourceJson(row.get("spec")));
        out.put("status", status);
        out.put("phase", status.get("phase"));
        out.put("runId", status.get("runId"));
        out.put("lastError", status.get("lastError"));
        return out;
    }

    /** 在动作库里按 spec.code 找内置动作（action.list 返回资源行原文，Java 侧比对）。 */
    private static Map<String, Object> findActionByCode(ScriptContext ctx, String code) {
        for (Map<String, Object> row : ctx.db.list(ctx.sql("action.list"))) {
            Map<String, Object> spec = OpsSupport.parseResourceJson(row.get("spec"));
            if (code.equals(String.valueOf(spec.get("code")))) {
                return row;
            }
        }
        return null;
    }

    /** fork 一个可编程 ctx（内部链式调用编排/运行端点用）。 */
    private static ScriptContext fork(ScriptContext ctx, String method, String path,
                                      Map<String, Object> body, String varName, Long varValue) {
        ScriptContext forked = new ScriptContext(ctx.db);
        com.bb_docs.hermitix.orbit.web.ServerRequest request = new com.bb_docs.hermitix.orbit.web.ServerRequest();
        request.method = method;
        request.path = path;
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        LinkedHashMap<String, String> vars = new LinkedHashMap<>();
        if (varName != null && varValue != null) {
            vars.put(varName, String.valueOf(varValue));
        }
        request.pathVars = vars;
        forked.request = request;
        forked.user = ctx.user;
        return forked;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<String, Object> env = (Map<String, Object>) raw;
        Object data = env.get("data");
        if (!(data instanceof Map)) {
            return null;
        }
        return (Map<String, Object>) data;
    }
}
