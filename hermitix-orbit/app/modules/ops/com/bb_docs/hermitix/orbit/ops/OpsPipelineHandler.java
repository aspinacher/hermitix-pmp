package com.bb_docs.hermitix.orbit.ops;

import java.util.UUID;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **编排**：{@code ops_pipeline} 的增删改查 + 执行 + 运行历史。
 *
 * <p>产品主线：机器（{@link OpsNodeHandler}）是 target，动作（{@link OpsActionHandler}）是
 * 可复用的命令模板，编排把 action 按序发到 target 上，每次执行落一条
 * {@code ops_run}（步骤结果内联 JSON）。</p>
 *
 * <p>步骤**整体内联**，不拆子表：旧设计把可选属性拆到三张表
 * （{@code ops_pipeline_step} / {@code _ext} / {@code _script}），读一次要 3 个 left join，
 * 而那两个附表各自只有一两个字段。一步的形状：</p>
 * <pre>
 *   {actionId, actionName, seq, targetType: NODE|TAGS, target,
 *    params:{}, timeoutSec, onError: STOP|CONTINUE, parallelGroup, captureVar}
 * </pre>
 */
public class OpsPipelineHandler implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 步骤默认超时（秒）。 */
    private static final int DEFAULT_TIMEOUT = 300;

    /** 步骤结果里"等待执行机回传"的状态。 */
    private static final String PENDING = "PENDING";

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.contains("/run")) {
            return run(ctx);
        }
        Long id = ctx.request.pathVar("id") == null ? null : ctx.pathId();
        switch (method) {
            case "GET":
                return id == null ? list(ctx) : detail(ctx, id);
            case "POST":
                return save(ctx, null);
            case "PUT":
                return id == null ? ctx.error(1001, "缺少 pipeline id") : save(ctx, id);
            case "DELETE":
                return id == null ? ctx.error(1001, "缺少 pipeline id") : delete(ctx, id);
            default:
                return ctx.error(405, "方法不支持");
        }
    }

    private Object list(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("pipeline.list"));
        List<Map<String, Object>> pipelines = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            pipelines.add(OpsSupport.flattenPipeline(row));
        }
        return ctx.ok(pipelines);
    }

    private Object detail(ScriptContext ctx, long id) {
        Map<String, Object> row = ctx.db.one(ctx.sql("pipeline.select"), Arrays.asList(id));
        return row == null ? ctx.error(1004, "编排不存在") : ctx.ok(OpsSupport.flattenPipeline(row));
    }
    private Object save(ScriptContext ctx, Long id) {
        Map<String, Object> body = ctx.request.body();
        String name = OpsSupport.text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "编排名不能为空");
        }
        if (id == null) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("pipeline.existsName"), Arrays.asList(name));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名编排已存在");
            }
        } else {
            // 改已有编排：行必须真实存在，且改名不得撞**别的**编排名（与新建同口径，S-205）。
            if (ctx.db.one(ctx.sql("pipeline.select"), Arrays.asList(id)) == null) {
                return ctx.error(1004, "编排不存在");
            }
            Map<String, Object> dup = ctx.db.one(ctx.sql("pipeline.existsNameExcl"), Arrays.asList(name, id));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名编排已存在");
            }
        }
        String now = ctx.now();
        if (id == null) {
            long pipelineId = ctx.db.insert(ctx.sql("pipeline.insert"), Arrays.asList(
                    name, OpsSupport.writeResourceJson(pipelineSpec(body)),
                    OpsSupport.writeResourceJson(pipelineStatus()),
                    UUID.randomUUID().toString().replace("-", ""),
                    ctx.user == null ? null : ctx.user.get("username"), now, now));
            return ctx.ok(Map.of("id", pipelineId, "saved", true));
        }
        ctx.db.execute(ctx.sql("pipeline.update"), Arrays.asList(
                name, OpsSupport.writeResourceJson(pipelineSpec(body)),
                OpsSupport.writeResourceJson(pipelineStatus()), now, id));
        return ctx.ok(Map.of("id", id, "saved", true));
    }

    private Object delete(ScriptContext ctx, long id) {
        ctx.db.execute(ctx.sql("pipeline.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }

    // ───────────────────── 执行 ─────────────────────

    /** POST /pipelines/{id}/run —— 执行一次。 */
    private Object run(ScriptContext ctx) {
        long pipelineId = ctx.pathId();
        Map<String, Object> pipelineRow = ctx.db.one(ctx.sql("pipeline.select"), Arrays.asList(pipelineId));
        if (pipelineRow == null) {
            return ctx.error(1004, "编排不存在");
        }
        Map<String, Object> pipeline = OpsSupport.flattenPipeline(pipelineRow);
        List<Map<String, Object>> steps = stepsOf(pipeline.get("steps"));
        if (steps.isEmpty()) {
            return ctx.error(1001, "该编排还没有步骤");
        }
        String now = ctx.now();
        String runName = "run-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long runId = ctx.db.insert(ctx.sql("run.insert"), Arrays.asList(
                runName,
                OpsSupport.writeResourceJson(nullSafe("pipeline", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(nullSafe(
                        "pipelineId", pipelineId,
                        "pipelineName", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(nullSafe(
                        "phase", "RUNNING", "results", "[]", "passed", 0, "failed", 0,
                        "triggerBy", OpsSupport.operator(ctx), "startTime", now)),
                UUID.randomUUID().toString().replace("-", ""),
                ctx.user == null ? null : ctx.user.get("username"), now, now));
        Map<String, String> vars = new LinkedHashMap<>();
        List<Map<String, Object>> results = new ArrayList<>();
        boolean stopRemaining = false;
        for (Map<String, Object> step : steps) {
            if (stopRemaining) {
                results.add(record(step, "SKIPPED", null, null, "（前一步失败，跳过）"));
                continue;
            }
            boolean failed = execStep(ctx, step, vars);
            results.add(record(step, failed ? "FAILED" : statusOf(step), null, null, null));
            // REMOTE 步骤不算失败也不算成功（在等 agent），因此不阻塞后续步骤
            stopRemaining = failed && !"CONTINUE".equalsIgnoreCase(OpsSupport.text(step.get("onError")));
        }
        return finish(ctx, runId, results);
    }

    /**
     * 执行一步。返回是否**失败**（真正跑挂了）；"已下发、等回传"不算失败。
     *
     * <p>目标两条路径：LOCAL 同步跑完；REMOTE 留给那台机器的 agent 来领
     * （步骤状态记 {@link #PENDING}，见 {@code OpsAgentHandler}）。</p>
     */
    private boolean execStep(ScriptContext ctx, Map<String, Object> step, Map<String, String> vars) {
        // S-309 R3-2：动作=ActionTemplate 资源——原始行经 flattenAction 还原旧形状（前端/执行链零改动）
        Map<String, Object> actionRow = step.get("actionId") == null
                ? null
                : ctx.db.one(ctx.sql("action.select"), List.of(OpsSupport.asLong(step.get("actionId"))));
        Map<String, Object> action = actionRow == null ? null : OpsSupport.flattenAction(actionRow);
        String command = action == null
                ? OpsSupport.text(step.get("command"))
                : OpsSupport.text(action.get("command"));
        if (command == null || command.isEmpty()) {
            step.put("_error", "动作不存在或没有命令");
            return true;
        }
        List<Map<String, Object>> targets = OpsSupport.resolveTargets(
                ctx, step.get("nodeId"), step.get("tags"));
        if (targets.isEmpty()) {
            step.put("_error", "未选择目标机器");
            return true;
        }
        /**
         * **脚本类型**（S-227）：动作库里声明的解释器（SHELL / BASH / PYTHON / GROOVY / POWERSHELL）。
         *
         * <p>此前这里写死 {@code "SHELL"}——**按脚本类型执行的能力早就建好了**
         * （{@code OpsSupport.runLocalScript} + agent 侧的 {@code SCRIPT:} 约定），
         * 只是**类型没从数据传到执行器**。现在补上这条链。</p>
         *
         * <p><b>解释器清单是数据（S-227）</b>：用户可自己加（如 RUBY / NODE），
         * 平台不再有「内置五种」的白名单。</p>
         *
         * <p><b>空值 ⇒ SHELL</b>（存量动作零行为变化：列的缺省值就是 SHELL）；
         * <b>非空但表里没配</b> ⇒ 执行时报**明确错误**（「解释器 X 未配置」），
         * **不偷偷回落 SHELL**——跑出来的结果与用户预期不符，那是最难查的一类。</p>
         */
        String interpreter = OpsSupport.interpreter(
                action == null ? null : String.valueOf(action.get("interpreter")));
        if (action == null) {
            // S-277 P0：自由脚本步骤（无 actionId）自带 language——动作库是模板不是白名单，
            // 步骤的命令不要求来自动作库；语言缺省 SHELL，声明了就按声明走。
            String stepLang = OpsSupport.interpreter(OpsSupport.text(step.get("language")));
            if (!stepLang.isEmpty()) {
                interpreter = stepLang;
            }
        }
        if (interpreter.isEmpty()) {
            interpreter = "SHELL";
        }
        // **参数声明一起传进去**（S-234 P1）：动作的参数声明里有 `defaultValue`，
        // 调用方没给参数时用它兜底——此前**只有前端读** defaultValue，
        // 绕过前端直调 API 时缺参不兜底，`{jar}` 原样留在命令里。
        String rendered = OpsSupport.render(command, step.get("params"), vars,
                action == null ? null : OpsSupport.text(action.get("params")));
        int timeout = step.get("timeoutSec") instanceof Number
                ? ((Number) step.get("timeoutSec")).intValue() : DEFAULT_TIMEOUT;

        boolean anyFailed = false;
        boolean dispatched = false;
        StringBuilder combined = new StringBuilder();
        Integer lastExit = null;
        for (Map<String, Object> node : targets) {
            combined.append("── ").append(OpsSupport.targetName(node)).append(" ──\n");
            if (OpsSupport.isLocal(node)) {
                OpsSupport.Exec exec = OpsSupport.runLocalScript(
                        ctx, interpreter, rendered, OpsSupport.text(step.get("workDir")), timeout);
                anyFailed = anyFailed || !exec.ok();
                lastExit = exec.exitCode();
                combined.append(exec.output()).append("\n");
            } else {
                dispatched = true;
                combined.append("已下发执行机任务，等待回传\n");
                step.put("_pending", true);
                step.put("_nodeId", node.get("id"));
                /**
                 * **REMOTE：把脚本类型与渲染后的命令交给 agent**（S-227）。
                 *
                 * <p>{@code kind} 用 agent 侧的约定 {@code SCRIPT:<解释器>}（见 {@code OpsRunner}）：
                 * agent 看到它就把命令落成临时文件、用对应解释器跑；没有它就按 {@code sh -c} 跑。</p>
                 *
                 * <p><b>命令模板与扩展名也一起下发</b>（{@code scriptCmd} / {@code scriptExt}）：
                 * 解释器清单是**数据**（表 {@code ops_interpreter}，用户可自己加），
                 * 而 agent 是**独立进程、不查数据库**——若让 agent 自己按类型名 switch，
                 * 就等于把写死的清单搬到 agent 里，用户新加的解释器 agent 照样不认。
                 * ⇒ <b>模板由平台查表后下发</b>，agent 只管照模板起进程。</p>
                 *
                 * <p>⚠️ <b>{@code command} 这一行是修一处既有隐患</b>：此前只 put 了
                 * {@code _command}（下划线开头，是**给人看**的），而 agent 读的是
                 * {@code command} ⇒ 「引用动作库里的动作 + 目标是非本机设备」这条组合，
                 * agent 侧会读到**空命令**、回 {@code Result(-1, "命令为空")}。
                 * 冒烟的 REMOTE fixture 里 step 直接带了 {@code command}，
                 * **没走「引用 action」这条路** ⇒ 这处一直没暴露。</p>
                 */
                step.put("kind", "SCRIPT:" + interpreter);
                step.put("command", rendered);
                // 解释器的命令模板与扩展名（查表；查不到就下发空串 ⇒ agent 报明确错误）
                step.put("scriptCmd", OpsSupport.interpreterCommand(ctx, interpreter));
                step.put("scriptExt", OpsSupport.interpreterExtension(ctx, interpreter));
            }
        }
        step.put("_command", rendered);
        step.put("_output", combined.toString());
        step.put("_exit", lastExit);
        if (!dispatched) {
            String captureVar = OpsSupport.text(step.get("captureVar"));
            if (captureVar != null && !anyFailed) {
                vars.put(captureVar, combined.toString().trim());
            }
        }
        return anyFailed;
    }

    /** 汇总本次运行并落库：有 PENDING 就留 RUNNING（等 agent 回传收敛）。 */
    private Object finish(ScriptContext ctx, long runId, List<Map<String, Object>> results) {
        int failed = 0;
        int unfinished = 0;
        for (Map<String, Object> r : results) {
            if ("FAILED".equals(r.get("status"))) {
                failed++;
            } else if (!isSettled(r.get("status"))) {
                // 只有 SUCCESS / FAILED / SKIPPED 是终结态。
                // PENDING（等 agent 领）与 RUNNING（领了没回传）都算未完成——
                // 只数 PENDING 会漏 RUNNING：agent 领走后 run 永远停在 RUNNING。
                unfinished++;
            }
        }
        String status = unfinished > 0
                ? "RUNNING"
                : (failed == 0 ? "SUCCESS" : "FAILED");
        int passed = results.size() - failed - unfinished;
        String now = ctx.now();
        // S-309 R3-3：Run 资源——读改写 status（phase/results/passed/failed/endTime 整列落回）
        Map<String, Object> runRow = ctx.db.one(ctx.sql("run.select"), Arrays.asList(runId));
        Map<String, Object> runStatus = runRow == null
                ? new LinkedHashMap<>() : OpsSupport.parseResourceJson(runRow.get("status"));
        runStatus.put("phase", status);
        runStatus.put("results", OpsSupport.json(results));
        runStatus.put("passed", passed);
        runStatus.put("failed", failed);
        runStatus.put("endTime", now);
        ctx.db.execute(ctx.sql("run.updateStatus"), Arrays.asList(
                OpsSupport.writeResourceJson(runStatus), now, runId));
        return ctx.ok(Map.of("runId", runId, "status", status,
                "passed", passed, "failed", failed, "unfinished", unfinished));
    }

    /** 步骤的最终状态：跑挂了 FAILED，等回传 PENDING，其余 SUCCESS。 */
    private static String statusOf(Map<String, Object> step) {
        return Boolean.TRUE.equals(step.get("_pending")) ? PENDING : "SUCCESS";
    }

    /** 造一条步骤结果（内联进 ops_run.results）。 */
    private static Map<String, Object> record(Map<String, Object> step, String status,
            Integer exitCode, String output, String message) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("seq", step.get("seq"));
        row.put("actionId", step.get("actionId"));
        row.put("actionName", step.get("actionName"));
        row.put("nodeId", step.get("_nodeId"));
        row.put("command", step.get("_command"));
        row.put("status", status);
        row.put("exitCode", exitCode != null ? exitCode : step.get("_exit"));
        String text = output != null ? output : OpsSupport.text(step.get("_output"));
        row.put("output", message != null ? message : OpsSupport.clip(text));
        row.put("error", step.get("_error"));
        return row;
    }

    // ───────────────────── 小工具 ─────────────────────

    /** 解析内联的 steps JSON；形状不对按空处理（保存端已校验）。 */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> stepsOf(Object raw) {
        // 资源 API 直建的编排：spec.steps 是真数组（JSON 落库读回即 List）——直接用；
        // handler 域创建的（EngineInstall 编排生成）：steps 是 JSON 字符串——解串。双形态兼容。
        if (raw instanceof List) {
            return (List<Map<String, Object>>) raw;
        }
        if (!(raw instanceof String) || ((String) raw).isBlank()) {
            return List.of();
        }
        try {
            return (List<Map<String, Object>>) JSON.readValue((String) raw, List.class);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 步骤的终结态：SUCCESS / FAILED / SKIPPED。其余（PENDING / RUNNING）算未完成。
     *  各 handler 各持一份：跨类静态方法在 javac -sourcepath 下会被漏符号。 */
    private static boolean isSettled(Object status) {
        String s = status == null ? "" : String.valueOf(status);
        return "SUCCESS".equals(s) || "FAILED".equals(s) || "SKIPPED".equals(s);
    }

    /** spec 组装（LinkedHashMap 容 null——description 可空，Map.of 会炸 NPE）。 */
    private static Map<String, Object> pipelineSpec(Map<String, Object> body) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("description", OpsSupport.text(body.get("description")));
        spec.put("steps", OpsSupport.json(body.get("steps")));
        spec.put("inputs", OpsSupport.json(body.get("inputs")));
        return spec;
    }

    /** 编排资源状态：常量 Active。 */
    private static Map<String, Object> pipelineStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "Active");
        return status;
    }

    /** 通用容 null 组装：k/v 成对，v 为 null 也照收（Map.of 会炸 NPE）。 */
    private static Map<String, Object> nullSafe(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
