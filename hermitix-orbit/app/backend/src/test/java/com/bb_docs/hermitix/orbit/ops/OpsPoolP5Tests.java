package com.bb_docs.hermitix.orbit.ops;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资源池的 **P5/S-215 吸并语义**：成员空间（node_kind）推导与混域拒绝、PERF 调度扩展
 * （ops_pool_sched 一条 API 写全）、软删（名字释放）、成员 role（CONTROLLER / WORKER）。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与其它插件单测同法）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class OpsPoolP5Tests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-pool-p5-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops-p5.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-234 P6 池侧：在用反查读 perf（场景绑定）与 mock（实例挂池）→ 两域 schema 与 SQL 也要装。
        // **按源分别守卫**（各自查一个代表 key）：合起来守卫会让「另一个测试类已 load 过 mock、
        // 但 perf 的代表 key 不在」时走进来重 load mock → SqlCatalog 撞「key 重复」（2026-11-12
        // 全量 mvn test 实测的顺序依赖错；单独跑不撞，故一直藏着）。
        if (!SqlCatalog.keys().contains("spec-performance.poolRef.usagesByPool")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        // 两源都必须真装上（守卫 key 若因 SQL 改名漂移而失效，这里立刻红，不拖到 SQL 调用才 panic）
        assertTrue(SqlCatalog.keys().contains("mock.instance.list"),
                "mock SQL 目录应已载入（代表 key mock.instance.list）");
        assertTrue(SqlCatalog.keys().contains("spec-performance.poolRef.usagesByPool"),
                "spec-performance SQL 目录应已载入（代表 key spec-performance.poolRef.usagesByPool）");
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from ops_pool_sched");
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool");
    }

    private ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        return pathVars;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private long create(Map<String, Object> body) {
        Map<String, Object> d = data(new OpsPoolHandler().handle(context("POST", null, body)));
        return ((Number) d.get("id")).longValue();
    }

    // ── 成员空间（node_kind） ───────────────────────────────────────────

    @Test
    void nodeKindDerivesFromDomains() {
        long perf = create(Map.of("name", "压测池", "domains", "PERF"));
        long mock = create(Map.of("name", "挡板池", "domains", "MOCK"));
        long plain = create(Map.of("name", "通用池"));
        assertEquals("EXECUTOR", data(new OpsPoolHandler().handle(context("GET", idPath(perf), null))).get("nodeKind"),
                "PERF 池的成员是执行机");
        assertEquals("OPS", data(new OpsPoolHandler().handle(context("GET", idPath(mock), null))).get("nodeKind"));
        assertEquals("OPS", data(new OpsPoolHandler().handle(context("GET", idPath(plain), null))).get("nodeKind"),
                "空 domains ＝ 通用 ⇒ 部署目标机空间");
    }

    @Test
    void mixedMockPerfRejected() {
        assertEquals(1005, code(new OpsPoolHandler().handle(context("POST", null,
                Map.of("name", "混域池", "domains", "MOCK,PERF")))), "两个成员空间混在一池没有语义");
        Map<String, Object> mixed = Map.of("name", "混域池", "domains", List.of("PERF", "MIDDLEWARE", "MOCK"));
        assertEquals(1005, code(new OpsPoolHandler().handle(context("POST", null, mixed))), "列表形态同样拒");
    }

    @Test
    void nodeKindChangeClearsMembers() {
        long id = create(Map.of("name", "可变池", "domains", "MOCK", "nodeIds", List.of(7, 8)));
        assertEquals(2, ((List<?>) data(new OpsPoolHandler().handle(context("GET", idPath(id), null))).get("nodeIds")).size());
        // domains 改成 PERF ⇒ 成员空间换掉 ⇒ 旧成员清空（跨空间成员没有语义）
        new OpsPoolHandler().handle(context("PUT", idPath(id),
                Map.of("name", "可变池", "domains", "PERF", "mode", "DIRECT", "strategy", "LEAST_BUSY")));
        Map<String, Object> after = data(new OpsPoolHandler().handle(context("GET", idPath(id), null)));
        assertEquals("EXECUTOR", after.get("nodeKind"));
        assertTrue(((List<?>) after.get("nodeIds")).isEmpty(), "成员空间变了 ⇒ 旧成员清空待人重选");
    }

    // ── PERF 调度扩展（ops_pool_sched） ────────────────────────────────

    @Test
    void perfSchedRoundTrip() {
        long id = create(Map.of("name", "压测池", "domains", "PERF",
                "mode", "MASTER_SLAVE", "strategy", "EXCLUSIVE", "maxConcurrency", 3,
                "nodeIds", List.of(1, 2), "controllerNodeId", 1));
        Map<String, Object> detail = data(new OpsPoolHandler().handle(context("GET", idPath(id), null)));
        assertEquals("MASTER_SLAVE", detail.get("mode"));
        assertEquals("EXCLUSIVE", detail.get("strategy"));
        assertEquals(3, ((Number) detail.get("maxConcurrency")).intValue());
        // role：controllerNodeId 指定的成员是控制机
        assertEquals("CONTROLLER", ((List<Map<String, Object>>) (Object) detail.get("members")).stream()
                .filter(m -> ((Number) m.get("nodeId")).intValue() == 1).findFirst().orElseThrow().get("role"));
        assertEquals("WORKER", ((List<Map<String, Object>>) (Object) detail.get("members")).stream()
                .filter(m -> ((Number) m.get("nodeId")).intValue() == 2).findFirst().orElseThrow().get("role"));
        // 非 PERF 池不带调度字段
        long mock = create(Map.of("name", "挡板池", "domains", "MOCK"));
        assertNull(data(new OpsPoolHandler().handle(context("GET", idPath(mock), null))).get("mode"),
                "非 PERF 池不落调度扩展");
    }

    @Test
    void perfSchedValidated() {
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                Map.of("name", "坏模式", "domains", "PERF", "mode", "CRON")))), "调度模式白名单");
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                Map.of("name", "坏策略", "domains", "PERF", "strategy", "RANDOM")))), "调度策略白名单");
    }

    // ── 软删（名字释放）与改名冲突 ─────────────────────────────────────

    @Test
    void softDeleteReleasesName() {
        long id = create(Map.of("name", "复用池", "domains", "PERF", "mode", "DIRECT", "strategy", "LEAST_BUSY"));
        assertEquals(Boolean.TRUE, data(new OpsPoolHandler().handle(context("DELETE", idPath(id), null))).get("deleted"));
        // 软删行不占名（uk 带 is_deleted）且调度扩展一并清掉
        assertNull(db.one("select mode from ops_pool_sched where pool_id = ?", List.of(id)), "软删清调度扩展");
        long again = create(Map.of("name", "复用池", "domains", "PERF", "mode", "DIRECT", "strategy", "LEAST_BUSY"));
        assertTrue(again > 0 && again != id, "删过同名可再建");
    }

    @Test
    void deleteBlockedWhileReferencedThenAllowed() {
        long id = create(Map.of("name", "被引池", "domains", "PERF", "mode", "DIRECT", "strategy", "LEAST_BUSY"));
        // perf 场景绑定（poolRef）——「在用」即拒删（S-234 P6 池侧）
        long scene = db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                java.util.Arrays.asList(7L, "performance", "绑定场景"));
        db.insert("insert into perf_scenario_pool_ref (scenario_id, pool_id) values (?, ?)",
                java.util.Arrays.asList(scene, id));
        assertEquals(1005, code(new OpsPoolHandler().handle(context("DELETE", idPath(id), null))), "在用即拒");
        // usages 明细（/{id}/usages 按 path 后缀分派）：一条场景绑定
        ScriptContext uctx = context("GET", idPath(id), null);
        uctx.request.path = "/api/v1/ops/pools/" + id + "/usages";
        assertEquals(1, rows(new OpsPoolHandler().handle(uctx)).size());
        // 解绑后可删
        db.execute("delete from perf_scenario_pool_ref where pool_id = ?", java.util.Arrays.asList(id));
        assertEquals(Boolean.TRUE, data(new OpsPoolHandler().handle(context("DELETE", idPath(id), null))).get("deleted"), "解绑后可删");
    }

    @Test
    void updateRenameCollisionRejected() {
        create(Map.of("name", "池甲", "domains", "MOCK"));
        long b = create(Map.of("name", "池乙", "domains", "MOCK"));
        assertEquals(1005, code(new OpsPoolHandler().handle(context("PUT", idPath(b),
                Map.of("name", "池甲", "domains", "MOCK")))), "改名撞已有名 → 1005（S-205 同族，update 也要查）");
    }
}
