package com.bb_docs.hermitix.orbit.executor;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 执行机心跳 {@link NodeHeartbeat}（`POST /api/v1/nodes/{nodeId}/heartbeat`）：真 SQLite
 *（本插件 `executor_node` + 性能域 `perf_execution` / `perf_execution_node`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉两处口径：① 心跳**只写「活着」的证据**（cpu / memory / last_heartbeat），**不写 `running_tasks`**
 * ——该列唯一属主是 claim/finish 的增减写，body 里的自报值一律丢弃（S-33 / 上游 P-15，「计数只增不减」的根）；
 * ② 响应回该节点**持有且未终局**的执行（PENDING / RUNNING / STOPPED），这是执行机发现「用户点了停止」
 * 的**停止指令通道**——DONE/FAILED 与别节点的执行都不在里面。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class NodeHeartbeatTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("executor.nodeHeartbeat.byId")) {
            SqlCatalog.loadText("executor", Files.readString(
                    Path.of("app/plugins/executor/sql/executor.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("node-heartbeat-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("executor.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // holdings 联查性能域的表，故一并建出来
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
        db.execute("delete from executor_node");
    }

    @Test
    void missingNodeReturns1004() {
        assertEquals(1004, code(new NodeHeartbeat().handle(ctx(999999L, Map.of()))));
    }

    @Test
    void heartbeatUpdatesLivenessOnlyAndReturnsUnfinishedHoldings() {
        long node = newNode("exec-1", 5);
        long other = newNode("exec-2", 0);
        long pending = execution("PENDING", node);
        long running = execution("RUNNING", node);
        long stopped = execution("STOPPED", node);
        execution("DONE", node);          // 终局：不进 holdings
        execution("RUNNING", other);      // 别节点：不进 holdings

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cpuUsage", 0.5);
        body.put("memoryUsage", 0.25);
        body.put("runningTasks", 999);    // 自报值应被丢弃

        Map<String, Object> data = data(new NodeHeartbeat().handle(ctx(node, body)));
        assertEquals(node, ((Number) data.get("nodeId")).longValue());

        List<Long> held = new ArrayList<>();
        for (Object item : (List<?>) data.get("holdings")) {
            held.add(((Number) ((Map<?, ?>) item).get("executionId")).longValue());
        }
        assertEquals(List.of(pending, running, stopped), held,
                "只回未终局的：DONE 与别节点的执行都不在（停止指令通道）");

        Map<String, Object> row = db.one("select cpu_usage, memory_usage, running_tasks, last_heartbeat"
                + " from executor_node where id = ?", Arrays.asList(node));
        assertEquals(0.5, ((Number) row.get("cpu_usage")).doubleValue(), 1e-9, "心跳写 cpu");
        assertEquals(0.25, ((Number) row.get("memory_usage")).doubleValue(), 1e-9, "心跳写 memory");
        assertNotNull(row.get("last_heartbeat"), "心跳写存活时间");
        assertEquals(5, ((Number) row.get("running_tasks")).intValue(),
                "running_tasks 不被心跳覆盖（S-33：唯一属主是 claim/finish 的增减写）");
    }

    @Test
    void nodeWithNoHoldingsReturnsEmptyList() {
        long node = newNode("idle-1", 0);
        Map<String, Object> data = data(new NodeHeartbeat().handle(ctx(node, Map.of())));
        assertEquals(List.of(), data.get("holdings"), "无持有 → 空名单（不报错）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long newNode(String name, int runningTasks) {
        return db.insert("insert into executor_node (name, address, status, running_tasks, concurrency)"
                        + " values (?, '127.0.0.1:9', 'ONLINE', ?, 1)",
                Arrays.asList(name, runningTasks));
    }

    private static long execution(String status, long node) {
        long executionId = db.insert("insert into perf_execution (project_id, work_type, scenario_id, status)"
                + " values (1, 'performance', 1, ?)", Arrays.asList(status));
        db.execute("insert into perf_execution_node (execution_id, node_id) values (?, ?)",
                Arrays.asList(executionId, node));
        return executionId;
    }

    private static ScriptContext ctx(long nodeId, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars.put("nodeId", String.valueOf(nodeId));
        request.body.putAll(body);
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
