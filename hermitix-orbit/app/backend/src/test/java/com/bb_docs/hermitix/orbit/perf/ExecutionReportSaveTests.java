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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行机回传压测结果（{@link ExecutionReportSave}）的**处理器层**用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>这是**执行机专属回传口**，钉住三件事：结果**幂等整体覆盖**（重复回传就地更新，明细先删后写不叠加）、
 * 失败率**可由失败数/总数推导**（执行机没给 errorRate 时），以及回传即**释放执行机并发位并删除持有行**
 * （否则节点永远「并发已满」，池子少一台）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ExecutionReportSaveTests {

    private static final long PROJECT = 9L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 71L;
    private static final long EXECUTION = 800L;
    private static final long NODE = 5L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.report.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("exec-report-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("report.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R2：释放并发位写 Machine.status（ops_resource 在 ops 插件 V1+V2 里）
        // V2 迁移引用 executor_node（旧执行机表）——须先建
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
        for (String table : List.of("perf_report_log", "perf_report_series", "perf_report_error",
                "perf_report_sampler", "perf_report", "perf_execution_node", "perf_execution",
                "perf_scenario", "executor_node")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void missingExecutionRejected() {
        assertEquals(1004, code(run(body(Map.of()))), "执行记录不存在 → 1004");
    }

    @Test
    void writesReportDerivesErrorRateAndFinishesExecution() {
        seedExecution();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalSamples", 200);
        metrics.put("failSamples", 10);
        metrics.put("avgRt", 42.5);
        Map<String, Object> payload = body(Map.of("metrics", metrics, "durationMs", 300_000,
                "samplers", List.of(Map.of("label", "登录", "samples", 200, "failures", 10)),
                "errors", List.of(Map.of("sampler", "登录", "errorType", "AssertionFailure", "count", 10)),
                "series", List.of(Map.of("t", 1000, "tps", 12.5))));
        payload.put("startTime", "2026-11-06 10:00:00");

        Map<String, Object> data = data(run(payload));

        assertNotNull(data.get("reportId"));
        Map<String, Object> report = db.one("select * from perf_report where execution_id = ?", List.of(EXECUTION));
        assertEquals("DONE", report.get("status"), "没给 status → 缺省 DONE");
        assertEquals(200, ((Number) report.get("total_samples")).intValue());
        assertEquals(0.05, ((Number) report.get("error_rate")).doubleValue(), 1e-9,
                "没给 errorRate → 由 失败数/总数 推导");
        assertEquals(1, count("select count(*) as c from perf_report_sampler"), "逐取样器落一行");
        assertEquals(1, count("select count(*) as c from perf_report_error"));
        assertEquals(1, count("select count(*) as c from perf_report_series"));

        Map<String, Object> execution = db.one("select * from perf_execution where id = ?", List.of(EXECUTION));
        assertEquals("DONE", execution.get("status"), "执行记录随之置完成");
        assertEquals(300, ((Number) execution.get("duration_sec")).intValue(), "耗时由毫秒换算成秒");
    }

    @Test
    void repeatReportOverwritesInPlace() {
        seedExecution();
        run(body(Map.of("metrics", Map.of("totalSamples", 100, "failSamples", 5),
                "samplers", List.of(Map.of("label", "首跑")))));
        long firstReportId = ((Number) db.one(
                "select id from perf_report where execution_id = ?", List.of(EXECUTION)).get("id")).longValue();

        run(body(Map.of("metrics", Map.of("totalSamples", 300, "failSamples", 3),
                "samplers", List.of(Map.of("label", "重跑", "samples", 300)))));

        assertEquals(1, count("select count(*) as c from perf_report"), "重复回传就地更新，不新增报告");
        long secondReportId = ((Number) db.one(
                "select id from perf_report where execution_id = ?", List.of(EXECUTION)).get("id")).longValue();
        assertEquals(firstReportId, secondReportId, "仍是同一份报告");
        assertEquals(300, ((Number) db.one(
                "select total_samples as t from perf_report where execution_id = ?", List.of(EXECUTION))
                .get("t")).intValue(), "指标被新值覆盖");
        assertEquals(1, count("select count(*) as c from perf_report_sampler"), "明细先删后写，不叠加");
        assertEquals("重跑", db.one("select label from perf_report_sampler").get("label"));
    }

    @Test
    void errorLogsAreCappedAtOneThousand() {
        seedExecution();
        // 只造「刚好越界」的 1001 条——逐条 execute 各自提交，多造就是白等
        List<Map<String, Object>> logs = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            logs.add(Map.of("t", i, "message", "失败样本 " + i));
        }

        run(body(Map.of("logs", logs)));

        assertEquals(1000, count("select count(*) as c from perf_report_log"), "报错日志封顶 1000 行（S-193）");
    }

    @Test
    void releasesExecutorNodeSlotAndDeletesHoldingRow() throws Exception {
        seedExecution();
        long nodeId = seedMachine("执行机A", 2);
        db.execute("insert into perf_execution_node (execution_id, node_id) values (?, ?)",
                List.of(EXECUTION, nodeId));

        run(body(Map.of()));

        assertEquals(1, runningTasks(nodeId), "回传即释放一个并发位");
        assertEquals(0, count("select count(*) as c from perf_execution_node"), "持有行被删（完成交割）");
    }

    @Test
    void withoutHoldingRowLeavesNodeCountAlone() throws Exception {
        seedExecution();
        long nodeId = seedMachine("执行机B", 3);

        run(body(Map.of()));

        assertEquals(3, runningTasks(nodeId), "没有持有行 → 不动并发位（不凭空减）");
    }

    @Test
    void metricsMaySitAtTopLevel() {
        seedExecution();

        Map<String, Object> data = data(run(body(Map.of("totalSamples", 50, "failSamples", 0))));

        assertNotNull(data.get("reportId"), "metrics 缺省时退回请求体顶层取值");
        assertEquals(50, ((Number) db.one("select total_samples as t from perf_report where execution_id = ?",
                List.of(EXECUTION)).get("t")).intValue());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedExecution() {
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '登录压测')",
                List.of(SCENARIO, PROJECT, TYPE));
        db.execute("insert into perf_execution (id, project_id, work_type, scenario_id, status, operator)"
                + " values (?, ?, ?, ?, 'RUNNING', 'alice')", List.of(EXECUTION, PROJECT, TYPE, SCENARIO));
    }

    /** S-309 R2：并发位种子=Machine 资源行。 */
    private static long seedMachine(String name, int runningTasks) {
        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time) "
                + "values ('Machine', ?, 'default', '{\"domain\":\"perf\"}', '{\"concurrency\":4}', '{\"phase\":\"ONLINE\",\"runningTasks\":" + runningTasks + "}', 1, ?, 'test', now(6), now(6))",
                List.of(name, UUID.randomUUID().toString().replace("-", "")));
    }

    /** S-309 R2：占用位活在 Machine.status JSON（H2 读回字符串/byte[] 都认）。 */
    @SuppressWarnings("unchecked")
    private static int runningTasks(long nodeId) throws Exception {
        Object raw = db.one("select status as s from ops_resource where id = ?", List.of(nodeId)).get("s");
        String text = raw instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(raw);
        Map<String, Object> status = new ObjectMapper().readValue(text, Map.class);
        return ((Number) status.get("runningTasks")).intValue();
    }

    private static Map<String, Object> body(Map<String, Object> fields) {
        return new LinkedHashMap<>(fields);
    }

    private static Object run(Map<String, Object> payload) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(EXECUTION));
        request.body = new LinkedHashMap<>(payload);
        ctx.request = request;
        return new ExecutionReportSave().handle(ctx);
    }

    private static int count(String sql) {
        return ((Number) db.one(sql).get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = envelope(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        Object data = envelope(raw).get("data");
        assertTrue(data instanceof Map, "成功应回 {reportId, executionId}：" + raw);
        return (Map<String, Object>) data;
    }
}
