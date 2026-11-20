package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PoolScheduler} 的**分配策略裁决**（TD-1）：PULL 模型下「这一单该不该给本机」——
 * 三种策略（LEAST_BUSY / EXCLUSIVE / ROUND_ROBIN）+ 资格成员过滤（离线跳过、主从只留控制机）。
 *
 * <p>S-309 R2：成员=Machine 资源（ops_resource，status JSON 带 phase/runningTasks）——夹具跑
 * **真插件迁移**（perf/ops/executor 三个 V1 + ops V2 资源模型）建出真表；Machine 行用 JSON
 * 文本直插（H2 实证：json 列收字符串）。`denyReason` / `advanceCursor` 是包可见静态（与既有
 * perf 测试同法直调）。</p>
 *
 * <p>**记不追**：`runningOf` 的「未命中返回 0」分支——唯一调用方 `leastBusyDeny`
 * 在 `denyReason` 已做过 `contains` 过滤后才进入，节点必在集合内，防御尾巴。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class PoolSchedulerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.poolRef.poolOf")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("pool-scheduler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("sched.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309：资源模型真 DDL（ops V2）——池成员 join 的就是它；库是全新的，迁移里的旧数据搬运全是空转
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from perf_scenario_pool_ref");
        db.execute("delete from perf_scenario");
        db.execute("delete from perf_pool_cursor");
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool_sched");
        db.execute("delete from ops_pool");
        db.execute("delete from ops_resource where kind = 'Machine'");
    }

    private ScriptContext context() {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return ctx;
    }

    /** 绑定了池的场景（含场景 id——denyReason / advanceCursor 都要它）。 */
    private record Pool(long poolId, long scenarioId, List<Long> nodes) {
    }

    private Pool pool(String strategy, String mode, List<String> statuses, List<Integer> running, List<String> roles) {
        long poolId = db.insert("insert into ops_pool (name, domains, node_kind, scope, is_deleted) "
                + "values ('调度池', 'PERF', 'EXECUTOR', 'PLATFORM', 0)", List.of());
        if (!"DIRECT".equals(mode) || !"LEAST_BUSY".equals(strategy)) {
            db.execute("insert into ops_pool_sched (pool_id, mode, strategy) values (?, ?, ?)",
                    Arrays.asList(poolId, mode, strategy));
        }
        List<Long> nodes = new ArrayList<>();
        for (int i = 0; i < statuses.size(); i++) {
            // S-309 R2：成员=Machine 资源（status JSON：phase/runningTasks）
            long nodeId = db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time) "
                            + "values ('Machine', ?, 'default', '{\"domain\":\"perf\"}', '{\"concurrency\":1}', ?, 1, ?, 'test', now(6), now(6))",
                    Arrays.asList("exec-" + poolId + "-" + i,
                            "{\"phase\":\"" + statuses.get(i) + "\",\"runningTasks\":" + running.get(i) + "}",
                            UUID.randomUUID().toString().replace("-", "")));
            nodes.add(nodeId);
            db.execute("insert into ops_pool_node (pool_id, node_id, role) values (?, ?, ?)",
                    Arrays.asList(poolId, nodeId, roles.get(i)));
        }
        long scenarioId = db.insert("insert into perf_scenario (project_id, work_type, name) values (7, 'performance', '调度场景')",
                List.of());
        db.execute("insert into perf_scenario_pool_ref (scenario_id, pool_id) values (?, ?)",
                Arrays.asList(scenarioId, poolId));
        return new Pool(poolId, scenarioId, nodes);
    }

    @Test
    void noPoolAllowsAnyNode() {
        long sid = db.insert("insert into perf_scenario (project_id, work_type, name) values (7, 'performance', '无池场景')",
                List.of());
        assertNull(PoolScheduler.denyReason(context(), sid, 999L), "没配池：任何节点都能领");
    }

    @Test
    void offlineMembersAreSkippedAndNonMembersDenied() {
        Pool p = pool("LEAST_BUSY", "DIRECT", List.of("ONLINE", "OFFLINE"), List.of(0, 0),
                List.of("WORKER", "WORKER"));
        assertEquals("不在本池的资格成员内",
                PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(1)),
                "离线成员被资格过滤跳过（continue）⇒ 按兜底拒（43）");
        assertEquals("不在本池的资格成员内",
                PoolScheduler.denyReason(context(), p.scenarioId(), 999L), "池外节点同样拒");
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)),
                "在线成员放行（LEAST_BUSY：两人都 0 任务，并列放行）");
    }

    @Test
    void masterSlaveKeepsControllerOnly() {
        Pool p = pool("LEAST_BUSY", "MASTER_SLAVE", List.of("ONLINE", "ONLINE"), List.of(0, 0),
                List.of("CONTROLLER", "WORKER"));
        assertEquals("不在本池的资格成员内",
                PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(1)),
                "主从模式下 WORKER 不是资格成员（continue）");
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)),
                "只剩控制机：单资格成员无可分配，直接放行");
    }

    @Test
    void exclusiveDeniesOnlyWhenSomebodyElseIsRunning() {
        Pool p = pool("EXCLUSIVE", "DIRECT", List.of("ONLINE", "ONLINE"), List.of(0, 0),
                List.of("WORKER", "WORKER"));
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)),
                "无人占用 ⇒ 放行");
        db.execute("update ops_resource set status = '{\"phase\":\"ONLINE\",\"runningTasks\":3}' where id = ?",
                List.of(p.nodes().get(1)));
        String denied = PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0));
        assertTrue(denied != null && denied.contains("EXCLUSIVE"), "有别的执行机在跑 ⇒ 拒：" + denied);
    }

    @Test
    void roundRobinRotatesByCursor() {
        Pool p = pool("ROUND_ROBIN", "DIRECT", List.of("ONLINE", "ONLINE"), List.of(0, 0),
                List.of("WORKER", "WORKER"));
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)), "游标为空 ⇒ 首轮轮到 #1");
        assertTrue(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(1))
                        .contains("本轮未轮到本机"), "非本轮节点拒");
        PoolScheduler.advanceCursor(context(), p.scenarioId(), p.nodes().get(0));
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(1)), "游标推进后轮到 #2");
        assertTrue(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0))
                .contains("本轮未轮到本机"));
        PoolScheduler.advanceCursor(context(), p.scenarioId(), p.nodes().get(1));
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)), "循环回 #1（取模）");
    }

    @Test
    void leastBusyDeniesBusierNode() {
        Pool p = pool("LEAST_BUSY", "DIRECT", List.of("ONLINE", "ONLINE"), List.of(0, 2),
                List.of("WORKER", "WORKER"));
        assertNull(PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(0)), "最闲者放行");
        String denied = PoolScheduler.denyReason(context(), p.scenarioId(), p.nodes().get(1));
        assertTrue(denied != null && denied.contains("LEAST_BUSY"), "忙者拒：" + denied);
    }
}
