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
 * 读场景高级配置 {@link AdvancedGet}：真 SQLite（内核 + 性能插件 schema）+ 真 SQL，直调 handler。
 *
 * <p>钉的是「**没配过也要能开箱即用**」：超时 / 聚合 / 结果输出 / 引擎各区块在无行时给默认值，
 * 而且这些默认能**被平台配置压制**（`perf.aggregate.sec` / `perf.log.level`）——否则脏配置或空库
 * 会让前端拿到 null 直接崩。另钉两条边界：**参数化文件驱动 csvDataSets 行**（即使没配过也出行）、
 * **口令回显脱敏**（明文回 `******`、引用回变量名、其余回空）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class AdvancedGetTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.advanced.get")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("advanced-get-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("advanced.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from sys_config");
        for (String table : List.of("perf_scenario_result_sink", "perf_scenario_engine", "perf_scenario_log",
                "perf_scenario_advanced", "perf_variable", "perf_domain_binding", "perf_csv_dataset",
                "perf_scenario_file", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void missingScenarioReturnsNotFound() {
        assertEquals(1004, code(new AdvancedGet().handle(ctx(999_999L))), "场景不存在要回 1004");
    }

    @Test
    void freshScenarioReturnsUsableDefaults() {
        long scenarioId = seedScenario(PROJECT);

        Map<String, Object> result = advanced(scenarioId);

        Map<String, Object> settings = map(result.get("settings"));
        assertEquals(10000, settings.get("connectTimeoutMs"), "超时默认 10s");
        assertEquals(10000, settings.get("responseTimeoutMs"));
        assertEquals(300, ((Number) settings.get("aggregateSec")).intValue(), "聚合默认 300s");
        assertNull(settings.get("responseCodes"), "没配响应码就是 null");
        assertEquals("ERROR", settings.get("logLevel"), "日志级别默认 ERROR");

        assertTrue(((List<?>) result.get("domains")).isEmpty());
        assertTrue(((List<?>) result.get("csvDataSets")).isEmpty());

        Map<String, Object> variables = map(result.get("variables"));
        assertEquals(List.of("ENV", "JMETER", "SYSTEM"), List.copyOf(variables.keySet()), "三类变量组恒在");
        assertTrue(((List<?>) variables.get("ENV")).isEmpty());

        Map<String, Object> sink = map(result.get("resultSink"));
        assertEquals(Boolean.FALSE, sink.get("enabled"));
        assertEquals("MYSQL", sink.get("sinkType"));
        assertEquals("perf_sample", sink.get("table"), "表名默认 perf_sample");
        assertEquals(AdvancedGet.DEFAULT_COLUMNS, sink.get("columns"), "字段映射给默认");
        assertEquals(100, ((Number) sink.get("batchSize")).intValue());

        Map<String, Object> engine = map(result.get("engine"));
        assertEquals("", engine.get("jmeter"), "没选引擎即空——执行机用默认");
        assertEquals("", engine.get("jdk"));
    }

    @Test
    void csvDataSetsFollowUploadedParamFiles() {
        long scenarioId = seedScenario(PROJECT);
        insertFile(scenarioId, "DATA", "users.csv");
        insertFile(scenarioId, "DATA", "orders.csv");
        insertFile(scenarioId, "JMX", "plan.jmx");

        List<?> rows = (List<?>) advanced(scenarioId).get("csvDataSets");

        assertEquals(2, rows.size(), "只有参数化文件（kind=DATA）出行，脚本不算");
        Map<String, Object> first = map(rows.get(0));
        assertEquals("users.csv", first.get("filename"));
        assertEquals(Boolean.FALSE, first.get("split"), "没配过默认为假");
        assertEquals(Boolean.FALSE, first.get("includeHeader"));
    }

    @Test
    void reflectsStoredConfiguration() {
        long scenarioId = seedScenario(PROJECT);
        db.execute("insert into perf_scenario_advanced (scenario_id, connect_timeout_ms, response_timeout_ms,"
                + " aggregate_sec, response_codes, update_time) values (?, 2500, 4000, 60, '200,302', '2026-11-05')",
                List.of(scenarioId));
        db.execute("insert into perf_scenario_log (scenario_id, log_level, update_time) values (?, 'DEBUG', '2026-01-01 00:00:00')",
                List.of(scenarioId));
        db.execute("insert into perf_domain_binding (scenario_id, domain, ip, enabled, order_index)"
                + " values (?, 'api.x.com', '10.0.0.1', 1, 0)", List.of(scenarioId));
        db.execute("insert into perf_scenario_engine (scenario_id, jmeter_version, jdk_version, update_time)"
                + " values (?, 'jmeter-5.6.3', 'jdk-17', '2026-01-01 00:00:00')", List.of(scenarioId));
        db.execute("insert into perf_scenario_result_sink (scenario_id, enabled, sink_type, endpoint, username,"
                + " secret, table_name, columns_spec, batch_size, update_time)"
                + " values (?, 1, 'INFLUXDB', 'http://influx', 'u', 'plain-pass', 'my_table', 'c1,c2', 500, '2026-01-01 00:00:00')",
                List.of(scenarioId));

        Map<String, Object> result = advanced(scenarioId);

        Map<String, Object> settings = map(result.get("settings"));
        assertEquals(2500, ((Number) settings.get("connectTimeoutMs")).intValue());
        assertEquals(4000, ((Number) settings.get("responseTimeoutMs")).intValue());
        assertEquals(60, ((Number) settings.get("aggregateSec")).intValue());
        assertEquals("200,302", settings.get("responseCodes"));
        assertEquals("DEBUG", settings.get("logLevel"));

        assertEquals(1, ((List<?>) result.get("domains")).size());
        Map<String, Object> domain = map(((List<?>) result.get("domains")).get(0));
        assertEquals("api.x.com", domain.get("domain"));
        assertEquals("10.0.0.1", domain.get("ip"));

        Map<String, Object> sink = map(result.get("resultSink"));
        assertEquals(Boolean.TRUE, sink.get("enabled"));
        assertEquals("INFLUXDB", sink.get("sinkType"));
        assertEquals("my_table", sink.get("table"));
        assertEquals(500, ((Number) sink.get("batchSize")).intValue());
        assertEquals("******", sink.get("secret"), "明文口令回显脱敏");
        assertNull(sink.get("secretEnv"), "明文口令没有外置变量名");

        Map<String, Object> engine = map(result.get("engine"));
        assertEquals("jmeter-5.6.3", engine.get("jmeter"));
        assertEquals("jdk-17", engine.get("jdk"));
    }

    @Test
    void externalSecretIsEchoedAsVariableNameNotMasked() {
        long scenarioId = seedScenario(PROJECT);
        db.execute("insert into perf_scenario_result_sink (scenario_id, enabled, sink_type, secret, update_time)"
                + " values (?, 1, 'MYSQL', 'env:INFLUX_TOKEN', '2026-01-01 00:00:00')", List.of(scenarioId));

        Map<String, Object> sink = map(advanced(scenarioId).get("resultSink"));

        assertEquals("INFLUX_TOKEN", sink.get("secretEnv"), "外置口令回显变量名，别当成掩码");
        assertEquals("", sink.get("secret"), "库里没存明文，secret 回空");
    }

    @Test
    void variablesAreGroupedByKindAndUnknownKindDropped() {
        long scenarioId = seedScenario(PROJECT);
        insertVariable(scenarioId, "ENV", "host", "x.com", 1);
        insertVariable(scenarioId, "ENV", "off", "y.com", 0);
        insertVariable(scenarioId, "JMETER", "p1", "v1", 1);
        insertVariable(scenarioId, "SYSTEM", "s1", "v2", 1);
        insertVariable(scenarioId, "BOGUS", "ghost", "v3", 1);

        Map<String, Object> variables = map(advanced(scenarioId).get("variables"));

        assertEquals(2, ((List<?>) variables.get("ENV")).size());
        assertEquals(1, ((List<?>) variables.get("JMETER")).size());
        assertEquals(1, ((List<?>) variables.get("SYSTEM")).size(), "白名单外的一律不进任意组");
        Map<String, Object> off = map(((List<?>) variables.get("ENV")).get(1));
        assertEquals("off", off.get("name"));
        assertEquals(Boolean.FALSE, off.get("enabled"), "enabled=0 回布尔假");
    }

    @Test
    void platformConfigOverridesAdvanceDefaults() {
        long scenarioId = seedScenario(PROJECT);
        db.execute("insert into sys_config (config_key, config_value) values ('perf.aggregate.sec', '45')");
        db.execute("insert into sys_config (config_key, config_value) values ('perf.log.level', 'INFO')");

        Map<String, Object> settings = map(advanced(scenarioId).get("settings"));

        assertEquals(45, ((Number) settings.get("aggregateSec")).intValue(), "库无行时回落平台配置");
        assertEquals("INFO", settings.get("logLevel"), "日志级别也回落平台配置");
    }

    @Test
    void dirtyPlatformConfigDoesNotSkewDefaults() {
        long scenarioId = seedScenario(PROJECT);
        db.execute("insert into sys_config (config_key, config_value) values ('perf.aggregate.sec', 'not-a-number')");
        db.execute("insert into sys_config (config_key, config_value) values ('perf.log.level', 'BOGUS')");

        Map<String, Object> settings = map(advanced(scenarioId).get("settings"));

        assertEquals(300, ((Number) settings.get("aggregateSec")).intValue(), "脏配置回落内置默认");
        assertEquals("ERROR", settings.get("logLevel"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static Map<String, Object> advanced(long scenarioId) {
        return (Map<String, Object>) data(new AdvancedGet().handle(ctx(scenarioId)));
    }

    private static ScriptContext ctx(long scenarioId) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ctx.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(scenarioId));
        request.pathVars = vars;
        ctx.request = request;
        return ctx;
    }

    private static long seedScenario(long projectId) {
        return db.insert("insert into perf_scenario (project_id, work_type, name, is_deleted) values (?, ?, ?, 0)",
                List.of(projectId, TYPE, "冒烟-" + System.nanoTime()));
    }

    private static void insertFile(long scenarioId, String kind, String filename) {
        db.execute("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                + " stored_path, create_time) values (?, ?, ?, ?, ?, ?, '2026-11-05')",
                List.of(PROJECT, TYPE, scenarioId, kind, filename, "store/" + filename));
    }

    private static void insertVariable(long scenarioId, String kind, String name, String value, int enabled) {
        db.execute("insert into perf_variable (scenario_id, kind, name, `value`, enabled, order_index)"
                + " values (?, ?, ?, ?, ?, 0)", List.of(scenarioId, kind, name, value, enabled));
    }

    private static int code(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }
}
