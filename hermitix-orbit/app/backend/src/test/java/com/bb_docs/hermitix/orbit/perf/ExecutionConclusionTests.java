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
 * 执行的**结论**：人工设置（{@link ExecutionConclusionSave}）与**按阈值自动判定**（{@link ExecutionConclusionAuto}）。
 *
 * <p>结论是**人**的判断（PENDING/PASS/FAIL/IGNORED），与执行**状态**是两件事。自动判定按
 * `perf.conclusion.max-error-rate`（默认 1%）：≤阈值 PASS、>阈值 FAIL、无报告 / 零样本 PENDING。
 * 真 SQLite 起库跑 handler，报告行用 {@link ExecutionReportSave} 造（与真实链路同源）。</p>
 */
class ExecutionConclusionTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.conclusion.getRaw")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("conclusion-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("conclusion.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核表（sys_config 等）——自动结论要读基础配置 perf.conclusion.max-error-rate
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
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
        for (String table : List.of("perf_report_log", "perf_report_series", "perf_report_error",
                "perf_report_sampler", "perf_report", "perf_execution_conclusion", "perf_execution_node",
                "perf_execution", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    private static ScriptContext ctx(long executionId, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        context.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(executionId));
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    /** 场景名在「项目 × 类型」内唯一（S-149）——多个执行各建一份，名字带上序号。 */
    private static int scenarioSeq = 0;

    private static long seedExecution() {
        long scenarioId = db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, TYPE, "冒烟脚本" + (++scenarioSeq)));
        return db.insert("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, ?, ?, 'DONE', '2026-11-04')", List.of(PROJECT, TYPE, scenarioId));
    }

    /** 用回传口造一份报告（与真实链路同源）：`errorRate` / `totalSamples` 进 perf_report。 */
    private static void seedReport(long executionId, double errorRate, long samples) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "DONE");
        body.put("metrics", Map.of("totalSamples", samples, "errorRate", errorRate));
        new ExecutionReportSave().handle(ctx(executionId, body));
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static String stateOf(long executionId) {
        Map<String, Object> row = db.one("select state from perf_execution_conclusion where execution_id = ?",
                List.of(executionId));
        return row == null ? null : String.valueOf(row.get("state"));
    }

    @Test
    void saveSetsConclusionForOwnedExecutionsOnly() {
        long mine = seedExecution();
        long foreign = db.insert("insert into perf_execution (project_id, work_type, scenario_id, status,"
                + " create_time) values (999, ?, 1, 'DONE', '2026-11-04')", List.of(TYPE));

        Map<String, Object> data = dataOf(new ExecutionConclusionSave().handle(ctx(0,
                Map.of("executionIds", List.of(mine, foreign), "state", "PASS", "note", "回归基准"))));

        assertEquals(1, ((Number) data.get("updated")).intValue(), "只处理本工作空间的执行");
        assertEquals("PASS", stateOf(mine));
        assertNull(stateOf(foreign), "别的工作空间的执行不该被写结论");
    }

    @Test
    void saveValidatesStateAndIds() {
        long executionId = seedExecution();
        assertEquals(1001, codeOf(new ExecutionConclusionSave().handle(ctx(0,
                Map.of("executionIds", List.of(executionId), "state", "DONE")))), "状态值不是合法结论");
        assertEquals(1001, codeOf(new ExecutionConclusionSave().handle(ctx(0,
                Map.of("executionIds", List.of(), "state", "PASS")))), "没给记录");
    }

    @Test
    void saveDefaultsToPendingWhenStateMissing() {
        long executionId = seedExecution();
        new ExecutionConclusionSave().handle(ctx(0, Map.of("executionIds", List.of(executionId))));
        assertEquals("PENDING", stateOf(executionId));
    }

    @Test
    void autoClassifiesByErrorRateThreshold() {
        long pass = seedExecution();
        long fail = seedExecution();
        long noReport = seedExecution();
        seedReport(pass, 0.0, 100);
        seedReport(fail, 0.9, 100);   // 远超默认 1% 阈值

        Map<String, Object> data = dataOf(new ExecutionConclusionAuto().handle(ctx(0,
                Map.of("executionIds", List.of(pass, fail, noReport)))));

        assertEquals(3, ((Number) data.get("updated")).intValue());
        assertEquals(1, ((Number) data.get("pass")).intValue());
        assertEquals(1, ((Number) data.get("fail")).intValue());
        assertEquals(1, ((Number) data.get("pending")).intValue(), "没回传报告 → 待定");
        assertEquals("PASS", stateOf(pass));
        assertEquals("FAIL", stateOf(fail));
        assertEquals("PENDING", stateOf(noReport));
    }

    @Test
    void autoRejectsEmptyIds() {
        assertEquals(1001, codeOf(new ExecutionConclusionAuto().handle(ctx(0, Map.of()))));
    }
}
