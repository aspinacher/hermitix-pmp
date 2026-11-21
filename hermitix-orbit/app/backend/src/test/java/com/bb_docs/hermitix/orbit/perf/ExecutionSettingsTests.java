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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行记录「**场景设置**」（{@link ExecutionSettings}，S-192）——返回这次执行**当时的快照**：
 * 引擎 / 运行时 / 延时 / 并发 + 压力组明细 + 串并行与出错处理。用内存 SQLite 起真库跑 handler
 * （同 {@code PerfPlanRunTests} 的轻量 harness，不依赖容器）。
 */
class ExecutionSettingsTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.execution.getSettings")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("exec-settings-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("settings.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from perf_execution_group");
        db.execute("delete from perf_execution_option");
        db.execute("delete from perf_execution");
    }

    private static ScriptContext ctx(Map<String, String> pathVars) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = pathVars;
        request.body = new LinkedHashMap<>();
        context.request = request;
        return context;
    }

    private static Map<String, String> vars(long executionId) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("id", String.valueOf(executionId));
        return map;
    }

    private static long createExecution() {
        return db.insert("insert into perf_execution (project_id, work_type, scenario_id, engine, runtime,"
                        + " delay_sec, users, duration_sec, status, create_time)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, 'DONE', '2026-11-04')",
                List.of(PROJECT, TYPE, 55L, "k6", "jdk17", 7, 20, 60));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    @Test
    void returnsExecutionSnapshotWithGroups() {
        long executionId = createExecution();
        db.execute("insert into perf_execution_group (execution_id, group_name, users, ramp_up_sec,"
                        + " duration_sec, mode, loops, delay_sec, on_error)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                List.of(executionId, "主压组", 20, 5, 60, "SERIAL", 0, 0, "CONTINUE"));
        db.execute("insert into perf_execution_option (execution_id, parallel, on_error) values (?, ?, ?)",
                List.of(executionId, 1, "STOP"));

        Map<String, Object> data = data(new ExecutionSettings().handle(ctx(vars(executionId))));

        @SuppressWarnings("unchecked")
        Map<String, Object> execution = (Map<String, Object>) data.get("execution");
        assertEquals("k6", execution.get("engine"));
        assertEquals("jdk17", execution.get("runtime"));
        assertEquals(7, ((Number) execution.get("delaySec")).intValue());
        assertEquals(20, ((Number) execution.get("users")).intValue());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) data.get("groups");
        assertEquals(1, groups.size());
        assertEquals("主压组", groups.get(0).get("groupName"));
        assertEquals(20, ((Number) groups.get(0).get("users")).intValue());

        assertEquals(Boolean.TRUE, data.get("parallel"));
        assertEquals("STOP", data.get("onError"));
    }

    @Test
    void missingOptionFallsBackToSerialContinue() {
        long executionId = createExecution();
        Map<String, Object> data = data(new ExecutionSettings().handle(ctx(vars(executionId))));
        assertEquals(Boolean.FALSE, data.get("parallel"), "没有 option 行时按「顺序」");
        assertEquals("CONTINUE", data.get("onError"), "没有 option 行时按「继续」");
        assertTrue(((List<?>) data.get("groups")).isEmpty());
    }

    @Test
    void unknownExecutionRejected() {
        assertEquals(1004, code(new ExecutionSettings().handle(ctx(vars(999999L)))));
    }

    @Test
    void otherProjectsExecutionNotFound() {
        long executionId = db.insert("insert into perf_execution (project_id, work_type, scenario_id,"
                        + " status, create_time) values (?, ?, ?, 'DONE', '2026-11-04')",
                List.of(999L, TYPE, 55L));
        // 项目隔离：别的项目的执行记录对本项目不可见
        Object envelope = new ExecutionSettings().handle(ctx(vars(executionId)));
        assertEquals(1004, code(envelope));
        assertNull(((Map<?, ?>) envelope).get("data"));
    }
}
