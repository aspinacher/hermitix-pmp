package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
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

/**
 * 执行机离线回收 {@link NodeOfflineReleaser}（订阅 `executor.node.offline`）：真 SQLite + 真 SQL 目录。
 *
 * <p>钉的是**掉线的执行怎么办**：执行机领走作业后掉线，作业会一直停在 RUNNING、并发位也一直占着——
 * 收到事件就把该节点持有的执行置 FAILED（note 记明原因）、**删掉持有行释放并发位**。
 * 只认事件名与载荷 `nodeId`（别的节点、别的载荷、非数 id 一律不动），且**不跨插件读表**。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NodeOfflineReleaserTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";
    private static final String EVENT = "executor.node.offline";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.executionNode.listByNode")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("node-offline-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("offline.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R2：离线回收同步归零 Machine.status.runningTasks（表在 ops 插件 V1+V2 里）
        // V2 迁移引用 executor_node（旧执行机表，alphabetically 先于 ops）——夹具同样先建
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
    void clean() {
        for (String table : List.of("perf_execution_node", "perf_execution", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void otherEventsAreIgnored() {
        long execution = seedHeldExecution("RUNNING", 11L);

        new NodeOfflineReleaser().handle(eventCtx("some.other.event", Map.of("nodeId", 11)));

        assertEquals("RUNNING", statusOf(execution), "不关自己的事件不动");
        assertEquals(1, holdingCount(execution));
    }

    @Test
    void payloadWithoutNodeIdIsIgnored() {
        long execution = seedHeldExecution("RUNNING", 11L);

        new NodeOfflineReleaser().handle(eventCtx(EVENT, Map.of()));
        new NodeOfflineReleaser().handle(eventCtx(EVENT, Map.of("nodeId", "not-a-number")));

        assertEquals("RUNNING", statusOf(execution), "认不出节点就什么都不做");
        assertEquals(1, holdingCount(execution));
    }

    @Test
    void failsHeldRunningExecutionAndReleasesTheHolding() {
        long execution = seedHeldExecution("RUNNING", 11L);

        new NodeOfflineReleaser().handle(eventCtx(EVENT, Map.of("nodeId", 11)));

        assertEquals("FAILED", statusOf(execution), "掉线的执行置 FAILED");
        assertNotNull(endTimeOf(execution), "要写结束时间");
        assertEquals("执行机离线，执行中断", noteOf(execution), "note 记明原因");
        assertEquals(0, holdingCount(execution), "持有行删掉 → 并发位释放");
    }

    @Test
    void onlyExecutionsHeldByTheOfflineNodeAreAffected() {
        long onNode11 = seedHeldExecution("RUNNING", 11L);
        long onNode22 = seedHeldExecution("RUNNING", 22L);

        new NodeOfflineReleaser().handle(eventCtx(EVENT, Map.of("nodeId", 11)));

        assertEquals("FAILED", statusOf(onNode11));
        assertEquals("RUNNING", statusOf(onNode22), "别的节点上跑着的执行不受影响");
        assertEquals(1, holdingCount(onNode22));
    }

    @Test
    void holdingIsReleasedEvenIfTheExecutionAlreadyFinished() {
        long execution = seedHeldExecution("DONE", 11L);

        new NodeOfflineReleaser().handle(eventCtx(EVENT, Map.of("nodeId", 11)));

        assertEquals("DONE", statusOf(execution), "已终态的不被改写（failRunning 带 status = 'RUNNING'）");
        assertEquals(0, holdingCount(execution), "但残留的持有行照样清掉，免占并发位");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 起一个「被某节点持有」的执行。 */
    private static long seedHeldExecution(String status, long nodeId) {
        long scenarioId = db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, TYPE, "冒烟-" + nodeId + "-" + status + "-" + System.nanoTime()));
        long execution = db.insert("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, ?, ?, ?, '2026-11-05')", List.of(PROJECT, TYPE, scenarioId, status));
        db.execute("insert into perf_execution_node (execution_id, node_id, claimed_time) values (?, ?, ?)",
                List.of(execution, nodeId, "2026-11-05 10:00:00"));
        return execution;
    }

    private static ScriptContext eventCtx(String event, Map<String, Object> payload) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.event = event;
        ctx.payload = new LinkedHashMap<>(payload);
        return ctx;
    }

    private static String statusOf(long executionId) {
        return (String) db.one("select status as s from perf_execution where id = ?", List.of(executionId)).get("s");
    }

    private static String noteOf(long executionId) {
        return (String) db.one("select note as n from perf_execution where id = ?", List.of(executionId)).get("n");
    }

    private static Object endTimeOf(long executionId) {
        return db.one("select end_time as e from perf_execution where id = ?", List.of(executionId)).get("e");
    }

    private static int holdingCount(long executionId) {
        return ((Number) db.one("select count(1) as c from perf_execution_node where execution_id = ?",
                List.of(executionId)).get("c")).intValue();
    }
}
