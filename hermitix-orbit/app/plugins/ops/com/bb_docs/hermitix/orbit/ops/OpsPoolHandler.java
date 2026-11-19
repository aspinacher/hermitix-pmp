package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **资源池**（`/api/v1/ops/pools`，`ops:view` 读，`ops:action` 写）——S-98 阶段①；P5/S-215 吸并三域。
 *
 * <p>平台级的**一组机器**（`ops_pool` + `ops_pool_node`）——跨域**统一**在此管理：压测执行机 /
 * 挡板部署环境 / 中间件…各域**引用**池（记 `pool_id`），不再各建一套。`form` 决定怎么放
 * （`CONTAINER` 容器 / `VM` 虚机 / `NONE` 只登记不部署）。</p>
 *
 * <p><b>作用域</b>（S-98 §2.1）：`scope` 三档——`PLATFORM`（全平台共享）/ `PROJECT`（某项目）/
 * `TYPE`（项目 × 类型，私有）。私有档记归属：`PROJECT` → `project_id`；`TYPE` → `project_id` + `work_type`；
 * `PLATFORM` 两列皆空。列表可按 `?scope=` / `?projectId=` 过滤（项目级消费方只看「平台 ∪ 自己的」）。</p>
 *
 * <p><b>可见域</b>（S-98a）：`domains` 多值（逗号分隔、大写去重、**空＝通用**）。域查资源带 `?domain=MOCK`，
 * 只回「含该域 **或** 为空」的池。**与作用域是两条正交轴**（作用域＝归谁；可见域＝给哪类用途看）。</p>
 *
 * <p><b>成员空间</b>（P5/S-215）：PERF 池的成员是**执行机**（`executor_node`），其余域是**部署目标机**
 * （`ops_node`）——两个 id 空间。`node_kind` 由 domains 推导（含 PERF ⇒ EXECUTOR）并落列防漂移；
 * 混合 MOCK+PERF 的池**创建即拒**。成员带 `role`（perf 主从的 CONTROLLER，经 `controllerNodeId` 指定）。</p>
 *
 * <p><b>PERF 调度语义</b>（P5/S-215）：`mode`（DIRECT / MASTER_SLAVE）· `strategy`
 * （ROUND_ROBIN / LEAST_BUSY / EXCLUSIVE）· `maxConcurrency`（0=不限）——落 `ops_pool_sched`
 * 扩展表（本域，池 CRUD 一条 API 写全）；perf 侧只读（消费方按 SQL key 读属主表）。
 * 调度算法与游标在 perf 插件。</p>
 *
 * <p><b>软删</b>（P5/S-215 统一 perf 语义）：唯一键带 is_deleted，软删行改名 `name#deleted-<id>`
 * 释放键。成员 `nodeIds` 为整体替换语义。</p>
 */
public class OpsPoolHandler implements ApiHandler {

    static final String SCOPE_PLATFORM = "PLATFORM";
    static final String SCOPE_PROJECT = "PROJECT";
    static final String SCOPE_TYPE = "TYPE";
    private static final List<String> SCOPES = List.of(SCOPE_PLATFORM, SCOPE_PROJECT, SCOPE_TYPE);

    /** 成员空间（P5/S-215）：PERF 池 = 执行机；其余 = 部署目标机。 */
    static final String KIND_EXECUTOR = "EXECUTOR";
    static final String KIND_OPS = "OPS";

    private static final List<String> MODES = List.of("DIRECT", "MASTER_SLAVE");
    private static final List<String> STRATEGIES = List.of("ROUND_ROBIN", "LEAST_BUSY", "EXCLUSIVE");

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        if ("GET".equals(method)) {
            if (!hasId) {
                List<Map<String, Object>> rows = filter(ctx, ctx.db.list(ctx.sql("pool.list")));
                for (Map<String, Object> row : rows) {
                    attachMembersAndSched(ctx, row);
                }
                return ctx.ok(rows);
            }
            // 「谁在用这个池」明细（S-234 P6 池侧，照制品侧 usages 的落法）；path 空安全（直调测试不设 path）
            if (ctx.request.path != null && ctx.request.path.endsWith("/usages")) {
                long uid = ctx.pathId();
                if (ctx.db.one(ctx.sql("pool.exists"), Arrays.asList(uid)) == null) {
                    return ctx.error(1004, "资源池不存在");
                }
                return ctx.ok(OpsPoolUsage.usages(ctx, uid));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("pool.get"), Arrays.asList(ctx.pathId()));
            if (row == null) {
                return ctx.error(1004, "资源池不存在");
            }
            attachMembersAndSched(ctx, row);
            return ctx.ok(row);
        }
        if ("DELETE".equals(method)) {
            long id = ctx.pathId();
            if (ctx.db.one(ctx.sql("pool.exists"), Arrays.asList(id)) == null) {
                return ctx.error(1004, "资源池不存在");
            }
            // 引用保护（S-234 P6 池侧）：还有场景绑定 / 挡板实例挂池就不许删——
            // 先解绑再删；明细见 GET /ops/pools/{id}/usages
            List<Map<String, Object>> usages = OpsPoolUsage.usages(ctx, id);
            if (!usages.isEmpty()) {
                return ctx.error(1005, "资源池仍在使用（" + OpsPoolUsage.summary(usages)
                        + "）——先解绑再删；明细见 GET /ops/pools/" + id + "/usages");
            }
            ctx.db.execute(ctx.sql("pool.memberClear"), Arrays.asList(id));
            ctx.db.execute(ctx.sql("pool.schedDelete"), Arrays.asList(id));
            ctx.db.execute(ctx.sql("pool.softDelete"), Arrays.asList(ctx.now(), id));
            return ctx.ok(Map.of("deleted", true));
        }
        return save(ctx, "POST".equals(method));
    }

    /** GET 附带：成员（nodeIds + members[{nodeId,role}]）与 PERF 调度字段（非 PERF 池不带）。 */
    private void attachMembersAndSched(ScriptContext ctx, Map<String, Object> row) {
        long id = OpsSupport.asLong(row.get("id"));
        List<Long> nodeIds = new ArrayList<>();
        List<Map<String, Object>> members = new ArrayList<>();
        for (Map<String, Object> m : ctx.db.list(ctx.sql("pool.members"), Arrays.asList(id))) {
            long nodeId = OpsSupport.asLong(m.get("nodeId"));
            nodeIds.add(nodeId);
            members.add(Map.of("nodeId", nodeId, "role", String.valueOf(m.get("role"))));
        }
        row.put("nodeIds", nodeIds);
        row.put("members", members);
        if (KIND_EXECUTOR.equals(String.valueOf(row.get("nodeKind")))) {
            Map<String, Object> sched = ctx.db.one(ctx.sql("pool.schedGet"), Arrays.asList(id));
            if (sched != null) {
                row.put("mode", sched.get("mode"));
                row.put("strategy", sched.get("strategy"));
                row.put("maxConcurrency", sched.get("maxConcurrency"));
            }
        }
    }

    private Object save(ScriptContext ctx, boolean create) {
        Map<String, Object> body = ctx.request.body();
        // 注意 OpsSupport.text 对空串**保留**（不置 null，S-56）——判空要连 isEmpty 一起看
        String name = OpsSupport.text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "池名不能为空");
        }
        String form = OpsSupport.nonEmpty(body.get("form"), "VM");
        if (!"CONTAINER".equals(form) && !"VM".equals(form) && !"NONE".equals(form)) {
            return ctx.error(1001, "部署形态只能是 CONTAINER / VM / NONE");
        }
        // 可见域：多值（列表或逗号串）→ 归一成「大写、去重、逗号分隔」；空＝通用
        String domains = normalizeDomains(body.get("domains"));
        // 成员空间（P5/S-215）：混合 MOCK+PERF 拒——两个空间的机器混在一池没有语义
        boolean forPerf = List.of(domains.split(",")).contains("PERF");
        if (forPerf && List.of(domains.split(",")).contains("MOCK")) {
            return ctx.error(1005, "一个池不能同时服务 MOCK 与 PERF（两者的成员分属不同机器空间）");
        }
        String nodeKind = forPerf ? KIND_EXECUTOR : KIND_OPS;

        // 作用域（S-98 §2.1）：私有档必须有归属
        String scope = OpsSupport.nonEmpty(body.get("scope"), SCOPE_PLATFORM).toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(scope)) {
            return ctx.error(1001, "作用域只能是 PLATFORM / PROJECT / TYPE");
        }
        Long projectId = null;
        String workType = null;
        if (!SCOPE_PLATFORM.equals(scope)) {
            projectId = OpsSupport.asLong(body.get("projectId"));
            if (projectId == null || projectId <= 0) {
                return ctx.error(1001, "项目级 / 类型级池必须指定 projectId");
            }
            if (SCOPE_TYPE.equals(scope)) {
                workType = OpsSupport.text(body.get("workType"));
                if (workType == null || workType.isEmpty()) {
                    return ctx.error(1001, "类型级池必须指定 workType");
                }
            }
        }

        // PERF 调度语义（P5/S-215）：仅 PERF 池持久化（落 ops_pool_sched）
        String mode = null;
        String strategy = null;
        long maxConcurrency = 0L;
        if (forPerf) {
            mode = OpsSupport.nonEmpty(body.get("mode"), "DIRECT").toUpperCase(Locale.ROOT);
            if (!MODES.contains(mode)) {
                return ctx.error(1001, "调度模式只能是 DIRECT / MASTER_SLAVE");
            }
            strategy = OpsSupport.nonEmpty(body.get("strategy"), "LEAST_BUSY").toUpperCase(Locale.ROOT);
            if (!STRATEGIES.contains(strategy)) {
                return ctx.error(1001, "调度策略只能是 ROUND_ROBIN / LEAST_BUSY / EXCLUSIVE");
            }
            Long mc = OpsSupport.asLong(body.get("maxConcurrency"));
            maxConcurrency = mc == null || mc < 0 ? 0L : mc;
        }

        String now = ctx.now();
        if (create) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("pool.existsName"), Arrays.asList(name));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名资源池已存在");
            }
            long id = ctx.db.insert(ctx.sql("pool.insert"),
                    Arrays.asList(name, form, domains, nodeKind, scope, projectId, workType,
                            OpsSupport.text(body.get("description")), now, now));
            setMembers(ctx, id, body.get("nodeIds"), body.get("controllerNodeId"), forPerf);
            saveSched(ctx, id, forPerf, mode, strategy, maxConcurrency);
            return ctx.ok(Map.of("id", id));
        }
        long id = ctx.pathId();
        Map<String, Object> old = ctx.db.one(ctx.sql("pool.get"), Arrays.asList(id));
        if (old == null) {
            return ctx.error(1004, "资源池不存在");
        }
        Map<String, Object> dup = ctx.db.one(ctx.sql("pool.existsNameExcl"), Arrays.asList(name, id));
        if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
            return ctx.error(1005, "同名资源池已存在");
        }
        ctx.db.execute(ctx.sql("pool.update"),
                Arrays.asList(name, form, domains, nodeKind, scope, projectId, workType,
                        OpsSupport.text(body.get("description")), now, id));
        // 成员空间变了（domains 改动跨过 PERF 边界）⇒ 旧空间的成员全部失效，清空待人重选
        if (!nodeKind.equals(String.valueOf(old.get("nodeKind")))) {
            ctx.db.execute(ctx.sql("pool.memberClear"), Arrays.asList(id));
        }
        setMembers(ctx, id, body.get("nodeIds"), body.get("controllerNodeId"), forPerf);
        saveSched(ctx, id, forPerf, mode, strategy, maxConcurrency);
        return ctx.ok(Map.of("id", id));
    }

    /** PERF 池落调度扩展（update 不存在即插入）；非 PERF 池清掉残留的扩展行。 */
    private void saveSched(ScriptContext ctx, long id, boolean forPerf,
                           String mode, String strategy, long maxConcurrency) {
        if (!forPerf) {
            ctx.db.execute(ctx.sql("pool.schedDelete"), Arrays.asList(id));
            return;
        }
        int updated = ctx.db.execute(ctx.sql("pool.schedUpdate"),
                Arrays.asList(mode, strategy, maxConcurrency, id));
        if (updated == 0) {
            ctx.db.execute(ctx.sql("pool.schedInsert"),
                    Arrays.asList(id, mode, strategy, maxConcurrency));
        }
    }

    /**
     * 列表过滤（可组合）：`?domain=`（含该域或空）· `?scope=`（精确）· `?projectId=`（精确）。
     * 未带任何参数则全量（平台管理页）。
     */
    private static List<Map<String, Object>> filter(ScriptContext ctx, List<Map<String, Object>> pools) {
        String domain = ctx.request.param("domain");
        String scope = ctx.request.param("scope");
        String projectRaw = ctx.request.param("projectId");
        String workTypeRaw = ctx.request.param("workType");
        boolean hasProject = projectRaw != null && !projectRaw.trim().isEmpty();
        boolean hasWorkType = workTypeRaw != null && !workTypeRaw.trim().isEmpty();
        long projectId = hasProject ? OpsSupport.asLong(projectRaw) : 0L;
        List<Map<String, Object>> kept = new ArrayList<>();
        for (Map<String, Object> pool : pools) {
            if (domain != null && !domain.trim().isEmpty() && !matchesDomain(pool, domain.trim())) {
                continue;
            }
            // `?scope=` 精确（平台管理页）；`?projectId=` 取「平台 ∪ 我项目可用的」（消费方语义）
            if (scope != null && !scope.trim().isEmpty()
                    && !scope.trim().equalsIgnoreCase(String.valueOf(pool.get("scope")))) {
                continue;
            }
            if (hasProject && !usableBy(pool, projectId, hasWorkType, workTypeRaw)) {
                continue;
            }
            kept.add(pool);
        }
        return kept;
    }

    /** 池对「项目 projectId（可选 workType）」是否可用：平台级恒可用；项目级须同项目；类型级须同项目同类型。 */
    private static boolean usableBy(Map<String, Object> pool, long projectId, boolean hasWorkType, String workType) {
        String scope = String.valueOf(pool.get("scope"));
        if (SCOPE_PLATFORM.equalsIgnoreCase(scope)) {
            return true;
        }
        boolean sameProject = OpsSupport.asLong(pool.get("projectId")) == projectId;
        if (SCOPE_PROJECT.equalsIgnoreCase(scope)) {
            return sameProject;
        }
        if (SCOPE_TYPE.equalsIgnoreCase(scope)) {
            return sameProject && (!hasWorkType
                    || workType.trim().equalsIgnoreCase(String.valueOf(pool.get("workType"))));
        }
        return false;
    }

    /** 池的 `domains` 为空（通用）或含 want（不分大小写）。 */
    private static boolean matchesDomain(Map<String, Object> pool, String want) {
        String domains = pool.get("domains") == null ? "" : pool.get("domains").toString().trim();
        if (domains.isEmpty()) {
            return true;
        }
        for (String item : domains.split(",")) {
            if (item.trim().equalsIgnoreCase(want)) {
                return true;
            }
        }
        return false;
    }

    /** 归一可见域：列表或逗号串 → 大写、去重、逗号分隔（空串＝通用）。 */
    private static String normalizeDomains(Object raw) {
        List<String> parts = new ArrayList<>();
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                parts.add(String.valueOf(item));
            }
        } else if (raw != null) {
            parts.addAll(Arrays.asList(String.valueOf(raw).split(",")));
        }
        List<String> cleaned = new ArrayList<>();
        for (String part : parts) {
            String token = part.trim().toUpperCase(Locale.ROOT);
            if (!token.isEmpty() && !cleaned.contains(token)) {
                cleaned.add(token);
            }
        }
        return String.join(",", cleaned);
    }

    /**
     * 整体替换池成员：清空后按 `nodeIds` 重建（幂等）。PERF 池可带 `controllerNodeId`
     * 指定控制机（主从模式）；非 PERF 池一律 WORKER（controllerNodeId 忽略）。
     */
    private void setMembers(ScriptContext ctx, long poolId, Object nodeIds, Object controllerNodeId,
                            boolean forPerf) {
        ctx.db.execute(ctx.sql("pool.memberClear"), Arrays.asList(poolId));
        if (!(nodeIds instanceof List<?> list)) {
            return;
        }
        Long controller = controllerNodeId == null ? null : OpsSupport.asLong(controllerNodeId);
        for (Object item : list) {
            long nodeId = OpsSupport.asLong(item);
            if (nodeId <= 0) {
                continue;
            }
            boolean isController = forPerf && controller != null && controller == nodeId;
            ctx.db.execute(ctx.sql("pool.memberAdd"),
                    Arrays.asList(poolId, nodeId, isController ? "CONTROLLER" : "WORKER"));
        }
    }
}