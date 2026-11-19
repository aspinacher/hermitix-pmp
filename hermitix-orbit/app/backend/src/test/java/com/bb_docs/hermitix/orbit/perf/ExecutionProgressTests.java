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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 执行机上报进度（{@link ExecutionProgress}）的处理器层用例：真 SQLite + 真 SQL 目录。
 *
 * <p>这是**执行机直调的平台级口**（不走项目段的成员校验），钉四件事：执行不在回 1004、
 * 进度落**扩展表** `perf_execution_node`（`pct` / 快照可为空）、账不到节点行时**静默丢**（0 行即止，不补插）、
 * 响应带回平台 `status`——执行机据它发现 STOPPED（停止通道的另一半）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ExecutionProgressTests {

    private static final long EXECUTION = 500L;
    private static final long SCENARIO = 9L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.execution.getForProgress")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("execution-progress-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("prog.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
        db.execute("delete from perf_execution_node");
        db.execute("delete from perf_execution");
    }

    @Test
    void missingExecutionRejected() {
        assertEquals(1004, code(run(String.valueOf(999999L), Map.of("pct", 1))), "执行不存在 → 1004");
    }

    @Test
    void recordsProgressAndReturnsStatus() {
        seedExecution("RUNNING");
        seedNode();

        Map<String, Object> data = data(run(String.valueOf(EXECUTION),
                Map.of("pct", 42, "snapshot", "{\"tps\":12.5}")));
        assertEquals("RUNNING", data.get("status"), "响应带回平台状态（停止通道的另一半）");

        Map<String, Object> row = db.one("select progress_pct as pct, progress_json as snap from"
                + " perf_execution_node where execution_id = ?", List.of(EXECUTION));
        assertEquals(42, ((Number) row.get("pct")).intValue(), "进度落扩展表");
        assertEquals("{\"tps\":12.5}", row.get("snap"), "快照原样透传（平台不解析语义）");
    }

    @Test
    void progressWithoutNodeRowIsSilentlyDropped() {
        seedExecution("RUNNING");   // 没有 perf_execution_node 行

        assertEquals("RUNNING", data(run(String.valueOf(EXECUTION), Map.of("pct", 7))).get("status"),
                "账不到节点行也不报错");
        assertEquals(0, ((Number) db.one("select count(*) as c from perf_execution_node").get("c")).intValue(),
                "不补插（进度上报里没有节点身份）");
    }

    @Test
    void absentSnapshotAndNonNumericPctStoreNull() {
        seedExecution("PENDING");
        seedNode();

        assertEquals("PENDING", data(run(String.valueOf(EXECUTION), Map.of("pct", "abc"))).get("status"),
                "pct 非数字 → 存空，不崩");
        Map<String, Object> row = db.one("select progress_pct as pct, progress_json as snap from"
                + " perf_execution_node where execution_id = ?", List.of(EXECUTION));
        assertNull(row.get("pct"), "非法 pct → null");
        assertNull(row.get("snap"), "没带快照 → null");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedExecution(String status) {
        db.execute("insert into perf_execution (id, project_id, work_type, scenario_id, status)"
                + " values (?, ?, 'performance', ?, ?)", List.of(EXECUTION, 1L, SCENARIO, status));
    }

    private static void seedNode() {
        db.execute("insert into perf_execution_node (execution_id, node_id) values (?, ?)",
                List.of(EXECUTION, 77L));
    }

    private static Object run(String executionId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", executionId);
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new ExecutionProgress().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }
}
