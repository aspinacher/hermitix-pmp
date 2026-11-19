package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **测试场景**（S-160：独立实体，可被**多个编排引用**）。
 *
 * <p>`GET .../perf-scenes` 列表 / `GET .../{id}` 详情（含脚本行与其线程组）/ `POST` 新建 /
 * `PUT .../{id}` 整体替换 / `DELETE .../{id}` 删除。</p>
 *
 * <p>**场景 vs 编排的分界**：场景只描述「由哪些脚本、按什么串/并行、用哪个引擎·资源池、延时多少」；
 * 「在这场编排里排第几、与前一个场景串还是并行」属**编排**（`perf_orch_scene`），不在这里。</p>
 */
public class PerfSceneHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String path = ctx.request.path == null ? "" : ctx.request.path;
        boolean hasId = path.matches(".*/\\d+$");
        if ("GET".equals(method)) {
            return hasId ? detail(ctx) : list(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return hasId ? save(ctx) : create(ctx);
    }

    /** 本项目 × 类型的场景清单（带脚本数）。 */
    private Object list(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("spec-performance.scene.list"),
                Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType())));
    }

    /** 场景详情：场景头 + 按序脚本行 + 每行的线程组。 */
    private Object detail(ScriptContext ctx) {
        long sceneId = ctx.pathId();
        if (!exists(ctx, sceneId)) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> scene = ctx.db.one(ctx.sql("spec-performance.scene.detail"), Arrays.asList(sceneId));
        List<Map<String, Object>> scripts = ctx.db.list(
                ctx.sql("spec-performance.sceneScript.list"), Arrays.asList(sceneId));
        for (Map<String, Object> script : scripts) {
            script.put("parallel", ((Number) script.get("parallel")).intValue() != 0);
            script.put("groups", new ArrayList<>(ctx.db.list(
                    ctx.sql("spec-performance.planStepGroup.listWithWait"), Arrays.asList(script.get("id")))));
        }
        scene.put("scripts", scripts);
        return ctx.ok(scene);
    }

    /** 新建：一次把场景头与脚本行都落下来（编辑器是一个整页弹窗，不必两步）。 */
    private Object create(ScriptContext ctx) {
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "场景名称不能为空");
        }
        Map<String, Object> body = ctx.request.body();
        Object badRef = checkRefs(ctx, body);
        if (badRef != null) {
            return badRef;
        }
        String now = ctx.now();
        long[] sceneId = {0};
        ctx.db.tx(() -> {
            sceneId[0] = ctx.db.insert(ctx.sql("spec-performance.scene.insert"),
                    Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType(), name,
                            body.get("description"),
                            ctx.user == null ? null : ctx.user.get("username"), now, now));
            apply(ctx, sceneId[0], name, body);
            return null;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", sceneId[0]);
        result.put("scripts", scriptsOf(body).size());
        return ctx.ok(result);
    }

    /** 整体替换：场景头属性 + 脚本行（先清后插）。 */
    private Object save(ScriptContext ctx) {
        long sceneId = ctx.pathId();
        if (!exists(ctx, sceneId)) {
            return ctx.error(1004, "场景不存在");
        }
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "场景名称不能为空");
        }
        Map<String, Object> body = ctx.request.body();
        Object badRef = checkRefs(ctx, body);
        if (badRef != null) {
            return badRef;
        }
        ctx.db.tx(() -> {
            apply(ctx, sceneId, name, body);
            return null;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", sceneId);
        result.put("scripts", scriptsOf(body).size());
        return ctx.ok(result);
    }

    /** 删除：**被编排引用则禁删**（不可逆动作要挡——先解除引用）。 */
    private Object remove(ScriptContext ctx) {
        long sceneId = ctx.pathId();
        if (!exists(ctx, sceneId)) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> refs = ctx.db.one(ctx.sql("spec-performance.scene.refCount"), Arrays.asList(sceneId));
        int referenced = refs == null || refs.get("c") == null ? 0 : ((Number) refs.get("c")).intValue();
        if (referenced > 0) {
            return ctx.error(1007, "该场景被 " + referenced + " 处编排引用，请先解除引用再删除");
        }
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("spec-performance.planStepGroup.deleteByScene"), Arrays.asList(sceneId));
            ctx.db.execute(ctx.sql("spec-performance.sceneScript.deleteByScene"), Arrays.asList(sceneId));
            ctx.db.execute(ctx.sql("spec-performance.scene.delete"), Arrays.asList(sceneId));
            return null;
        });
        return ctx.ok(Map.of("deleted", true));
    }

    /** 落场景头属性 + 脚本行（新建与替换共用同一套口径）。 */
    private void apply(ScriptContext ctx, long sceneId, String name, Map<String, Object> body) {
        Integer delaySec = PerfSupport.asInt(body.get("delaySec"));
        ctx.db.execute(ctx.sql("spec-performance.scene.update"),
                Arrays.asList(name, body.get("description"),
                        PerfSupport.truthy(body.get("scriptParallel"), false) ? 1 : 0,
                        PerfSupport.text(body.get("engine"), null),
                        PerfSupport.text(body.get("runtime"), null),
                        body.get("poolId") instanceof Number ? ((Number) body.get("poolId")).longValue() : null,
                        PerfSupport.asLong(body.get("monitorNodeId")),
                        delaySec == null ? 0 : delaySec, ctx.now(), sceneId));
        PerfSceneScripts.replace(ctx, sceneId, scriptsOf(body));
    }

    /**
     * **保存场景前的引用校验**（S-234 P0）：监控节点 · 引擎 · 资源池。
     *
     * <p>三条都用同一句式：「给了 id 就必须是真东西」——防悬空引用。</p>
     *
     * <p><b>为什么现在才加</b>：此前只校验了监控节点，**引擎与资源池都不校验**：
     * 引擎填错（自由文本）一路带到执行机才炸（`PerfSupport.engineScriptFormat` 查不到回落 "jmx"
     * ⇒ 拿 JMeter 去跑非 JMX 脚本）；资源池填不存在 ⇒ 场景保存成功，
     * 而执行时 {@code execution.candidates} 的池分支永远匹配不上 ⇒
     * <b>那个作业谁都领不到，永久 PENDING</b>——静默到没人查。</p>
     */
    private Object checkRefs(ScriptContext ctx, Map<String, Object> body) {
        Object bad = checkMonitorNode(ctx, body);
        if (bad != null) {
            return bad;
        }
        bad = checkEngine(ctx, body);
        if (bad != null) {
            return bad;
        }
        return checkPool(ctx, body);
    }

    /**
     * 绑定的**引擎**（S-234 P0 补校验、P-234 P4 扩层级）：给了 code 就必须是真引擎。
     *
     * <p>空 = 不指定（就近继承：脚本 > 场景）。**不校验「空」**——继承是既有语义，
     * 只有「填了却不存在」才是错。</p>
     *
     * <p><b>为什么递归校验所有层级</b>（S-234 P4）：引擎这个字段在**三个层级**上都有
     * （场景 {@code perf_plan_group} / 脚本行 {@code perf_plan_step} / 测试单元
     * {@code perf_plan_step_group}），此前**只校验了场景那一层** ⇒
     * 在脚本行或单元里填个不存在的引擎，照样能存进去、照样带到执行机才炸
     * （{@code PerfSupport.engineScriptFormat} 认不出就回落 {@code jmx}
     * ⇒ 拿 JMeter 去跑非 JMX 脚本）。
     * ⇒ <b>一处管住所有层级</b>：谁填错谁报错，保存时就拦住。</p>
     */
    private Object checkEngine(ScriptContext ctx, Map<String, Object> body) {
        Object bad = checkEngineCode(ctx, PerfSupport.text(body.get("engine"), null), "场景");
        if (bad != null) {
            return bad;
        }
        Object scripts = body.get("scripts");
        if (scripts instanceof List<?> rows) {
            for (int i = 0; i < rows.size(); i++) {
                if (!(rows.get(i) instanceof Map<?, ?> script)) {
                    continue;
                }
                bad = checkEngineCode(ctx, PerfSupport.text(script.get("engine"), null), "脚本行");
                if (bad != null) {
                    return bad;
                }
                Object units = script.get("groups");
                if (units instanceof List<?> unitRows) {
                    for (Object unit : unitRows) {
                        if (!(unit instanceof Map<?, ?> row)) {
                            continue;
                        }
                        bad = checkEngineCode(ctx, PerfSupport.text(row.get("engine"), null), "测试单元");
                        if (bad != null) {
                            return bad;
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * 校验一个引擎 code：空 = 不校验（继承语义）；非空 = 必须在引擎清单里。
     *
     * <p>判据用 {@code PerfSupport.engineExists}（与 {@code perf.engines} 清单同一口径），
     * **不用** {@code engineCatalog.codeExists} 那条 SQL——后者只查表，
     * 表取不到（老库 / 表未建）时恒判「不存在」，会把**合法的引擎**也拦下来。</p>
     */
    private Object checkEngineCode(ScriptContext ctx, String engine, String where) {
        if (engine == null || engine.isBlank()) {
            return null;
        }
        return PerfSupport.engineExists(ctx, engine)
                ? null
                : ctx.error(1001, where + "的引擎不存在：" + engine + "（先到「压测引擎」里添加该引擎）");
    }

    /**
     * 绑定的**资源池**（S-234 P0）：项目池或全局池二选一，都不中即不存在。
     *
     * <p>口径与 {@code ScenarioRunConfigSave} 的既有写法一致（那里是场景↔池的引用表，
     * 这里是场景头上的 {@code pool_id} 列，**同一个池、两条引用路径**）。</p>
     */
    private Object checkPool(ScriptContext ctx, Map<String, Object> body) {
        Long poolId = PerfSupport.asLong(body.get("poolId"));
        if (poolId == null || poolId <= 0) {
            return null;
        }
        boolean projectPool = ctx.db.one(ctx.sql("spec-performance.pool.idExists"),
                Arrays.asList(poolId, ctx.requireProjectId(), ctx.requireWorkType())) != null;
        boolean globalPool = !projectPool && ctx.db.one(ctx.sql("spec-performance.pool.globalIdExists"),
                Arrays.asList(poolId)) != null;
        return (projectPool || globalPool) ? null : ctx.error(1004, "资源池不存在：" + poolId);
    }

    /**
     * 绑定的**监控拓扑节点**（S-198）：给了 id 就必须是本工作空间内的真实节点（防悬空引用）。
     * 空 = 不绑定。绑到任一节点即采集该节点**子树**下的全部主机。
     */
    private Object checkMonitorNode(ScriptContext ctx, Map<String, Object> body) {
        Long nodeId = PerfSupport.asLong(body.get("monitorNodeId"));
        if (nodeId == null) {
            return null;
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.monitorTopology.get"),
                Arrays.asList(nodeId, ctx.requireProjectId(), ctx.requireWorkType()));
        return row == null ? ctx.error(1004, "绑定的监控节点不存在") : null;
    }

    private List<?> scriptsOf(Map<String, Object> body) {
        return body.get("scripts") instanceof List ? (List<?>) body.get("scripts") : List.of();
    }

    private boolean exists(ScriptContext ctx, long sceneId) {
        return ctx.db.one(ctx.sql("spec-performance.scene.idExists"),
                Arrays.asList(sceneId, ctx.requireProjectId(), ctx.requireWorkType())) != null;
    }

    /** 取校验过的场景名（空 → null，由调用方回 1001）。 */
    private String name(ScriptContext ctx) {
        Object raw = ctx.request.body().get("name");
        if (raw == null) {
            return null;
        }
        String name = raw.toString().trim();
        return name.isEmpty() ? null : name;
    }
}
