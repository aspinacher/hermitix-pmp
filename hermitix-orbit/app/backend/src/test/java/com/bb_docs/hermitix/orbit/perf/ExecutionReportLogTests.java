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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行**报错日志**（S-193）：执行机回传 `logs` → 落 `perf_report_log` → 详情接口返回；
 * **封顶 1000 行**。真 SQLite 起库跑 handler（同 {@code PerfPlanRunTests} 的轻量 harness）。
 */
class ExecutionReportLogTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.reportLog.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("report-log-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("log.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        for (String table : List.of("perf_report_log", "perf_report_series", "perf_report_error",
                "perf_report_sampler", "perf_report", "perf_execution_node", "perf_execution", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    private static ScriptContext ctx(String method, long executionId, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        context.user = Map.of("username", "agent");
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(executionId));
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    private static long seedExecution() {
        long scenarioId = db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, TYPE, "冒烟脚本"));
        return db.insert("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, ?, ?, 'RUNNING', '2026-11-04')", List.of(PROJECT, TYPE, scenarioId));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> logsOf(Object envelope) {
        return (List<Map<String, Object>>) data(envelope).get("logs");
    }

    @Test
    void roundTripLogs() {
        long executionId = seedExecution();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "DONE");
        body.put("metrics", Map.of("totalSamples", 10, "failSamples", 2));
        body.put("logs", List.of(
                Map.of("t", 1000, "sampler", "登录", "level", "ERROR", "message", "500 服务异常"),
                Map.of("t", 2000, "sampler", "支付", "message", "timeout")));
        new ExecutionReportSave().handle(ctx("POST", executionId, body));

        List<Map<String, Object>> logs = logsOf(new ExecutionReportGet().handle(ctx("GET", executionId, null)));
        assertEquals(2, logs.size());
        assertEquals("登录", logs.get(0).get("sampler"));
        assertEquals("ERROR", logs.get(0).get("level"));
        assertEquals("500 服务异常", logs.get(0).get("message"));
        assertEquals(1000L, ((Number) logs.get(0).get("t")).longValue());
        // 没给 level 时默认 ERROR
        assertEquals("ERROR", logs.get(1).get("level"));
    }

    @Test
    void noReportYetReturnsEmptyLogs() {
        long executionId = seedExecution();
        assertTrue(logsOf(new ExecutionReportGet().handle(ctx("GET", executionId, null))).isEmpty());
    }
}
