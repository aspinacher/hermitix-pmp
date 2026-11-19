package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 停止执行 {@link ExecutionStop}：真 SQLite（内核 + 性能插件 schema）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：只有**在飞**（PENDING / RUNNING）才停得动，**已结束的一律拒**（否则会凭空改一个
 * 已归档的结论）；定位按 **`id × 项目 × 工作类型`** 三元，别的项目的执行停不了（越权防护）；
 * 停止**不释放持有**——执行机还跑着这条执行，得等它回传终态报告才删持有行（提前删会让执行机
 * 的「停止」信号看不到）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ExecutionStopTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.execution.stop")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("execution-stop-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("stop.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("perf_execution_node", "perf_execution", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void stopsPendingExecution() {
        long executionId = seedExecution(PROJECT, "PENDING");

        Map<String, Object> data = data(new ExecutionStop().handle(ctx(executionId, null)));

        assertEquals(executionId, data.get("executionId"));
        assertEquals("STOPPED", data.get("status"));
        assertEquals("STOPPED", statusOf(executionId));
        assertNotNull(endTimeOf(executionId), "停止要写结束时间");
    }

    @Test
    void stopsRunningExecution() {
        long executionId = seedExecution(PROJECT, "RUNNING");

        new ExecutionStop().handle(ctx(executionId, null));

        assertEquals("STOPPED", statusOf(executionId));
    }

    @Test
    void rejectsExecutionThatAlreadyFinished() {
        long done = seedExecution(PROJECT, "DONE");

        ApiException rejected = assertThrows(ApiException.class, () -> new ExecutionStop().handle(ctx(done, null)));

        assertTrue(rejected.getMessage().contains("已结束"), "要说清为什么停不了：" + rejected.getMessage());
        assertEquals("DONE", statusOf(done), "被拒就不该动它");
    }

    @Test
    void missingExecutionReturnsNotFound() {
        assertEquals(1004, code(new ExecutionStop().handle(ctx(999_999L, null))));
    }

    @Test
    void scopedByProjectAndWorkType() {
        long otherProject = seedExecution(12345L, "RUNNING");

        assertEquals(1004, code(new ExecutionStop().handle(ctx(otherProject, null))),
                "别的项目的执行停不了");
        assertEquals("RUNNING", statusOf(otherProject));
    }

    @Test
    void requiresProjectAndWorkTypeContext() {
        long executionId = seedExecution(PROJECT, "RUNNING");

        assertThrows(ApiException.class, () -> new ExecutionStop().handle(ctx(executionId, null, TYPE)),
                "缺项目上下文要拒");
        assertThrows(ApiException.class, () -> new ExecutionStop().handle(ctx(executionId, PROJECT, null)),
                "缺工作类型要拒");
        assertEquals("RUNNING", statusOf(executionId));
    }

    @Test
    void stopKeepsTheHoldingRow() {
        long executionId = seedExecution(PROJECT, "RUNNING");
        hold(executionId, 42L);

        new ExecutionStop().handle(ctx(executionId, null));

        assertEquals(1, holdingCount(executionId),
                "停止不释放持有：执行机要看得到 STOPPED 才会去停引擎");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(long executionId, Map<String, Object> body) {
        return ctx(executionId, PROJECT, TYPE);
    }

    private static ScriptContext ctx(long executionId, Long projectId, String workType) {
        ScriptContext ctx = new ScriptContext(db);
        if (projectId != null) {
            Map<String, Object> project = new LinkedHashMap<>();
            project.put("id", projectId);
            ctx.project = project;
        }
        ctx.workType = workType;
        ctx.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(executionId));
        request.pathVars = vars;
        ctx.request = request;
        return ctx;
    }

    private static long seedExecution(long projectId, String status) {
        long scenarioId = db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(projectId, TYPE, "冒烟-" + projectId + "-" + status + "-" + System.nanoTime()));
        return db.insert("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, ?, ?, ?, '2026-11-05')", List.of(projectId, TYPE, scenarioId, status));
    }

    private static void hold(long executionId, long nodeId) {
        db.execute("insert into perf_execution_node (execution_id, node_id, claimed_time) values (?, ?, ?)",
                List.of(executionId, nodeId, "2026-11-05 10:00:00"));
    }

    private static String statusOf(long executionId) {
        return (String) db.one("select status as s from perf_execution where id = ?", List.of(executionId)).get("s");
    }

    private static Object endTimeOf(long executionId) {
        return db.one("select end_time as e from perf_execution where id = ?", List.of(executionId)).get("e");
    }

    private static int holdingCount(long executionId) {
        return ((Number) db.one("select count(1) as c from perf_execution_node where execution_id = ?",
                List.of(executionId)).get("c")).intValue();
    }

    private static int code(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }
}
