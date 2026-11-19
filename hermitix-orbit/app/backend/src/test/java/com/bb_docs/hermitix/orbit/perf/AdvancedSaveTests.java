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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 保存场景高级配置 {@link AdvancedSave}：真 SQLite + 真 SQL，整片覆盖后经 {@link AdvancedGet} 读回。
 *
 * <p>钉的是「**整体替换 + 取值收口**」：一次 PUT 把各区块先清后写（前端可在本地随意增删行）；
 * 越界输入要被收住而不是落库——不属于本场景的参数化文件忽略、变量 `kind` 白名单外忽略、
 * 日志级别白名单外回落默认、数据源类型白名单外回落 MYSQL；两条安全语义：**口令可外置**（给
 * `secretEnv` 只存 `env:名字` 不落明文）、**掩码回传保留原值**（前端原样回 `******` 时不把口令写成星号）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class AdvancedSaveTests {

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
        Path root = TestTemp.dir("advanced-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("advanced-save.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        Map<String, Object> body = new LinkedHashMap<>();
        assertEquals(1004, code(new AdvancedSave().handle(ctx(999_999L, body))));
    }

    @Test
    void requiresProjectAndWorkTypeContext() {
        long scenarioId = seedScenario(PROJECT);
        assertThrows(ApiException.class,
                () -> new AdvancedSave().handle(ctx(scenarioId, new LinkedHashMap<>(), null, TYPE)),
                "缺项目上下文要拒");
        assertThrows(ApiException.class,
                () -> new AdvancedSave().handle(ctx(scenarioId, new LinkedHashMap<>(), PROJECT, null)),
                "缺工作类型要拒");
    }

    @Test
    void saveThenReadBackRoundTripAndUpdateInPlace() {
        long scenarioId = seedScenario(PROJECT);

        Map<String, Object> settings = row("connectTimeoutMs", 2500, "responseTimeoutMs", 4000,
                "aggregateSec", 60, "responseCodes", "200,302", "logLevel", "DEBUG");
        Map<String, Object> body = row("settings", settings, "engine", row("jmeter", "jmeter-5.6.3", "jdk", "jdk-17"));
        assertEquals(Boolean.TRUE, data(new AdvancedSave().handle(ctx(scenarioId, body))).get("saved"));

        Map<String, Object> after = advanced(scenarioId);
        Map<String, Object> readSettings = map(after.get("settings"));
        assertEquals(2500, ((Number) readSettings.get("connectTimeoutMs")).intValue());
        assertEquals("200,302", readSettings.get("responseCodes"));
        assertEquals("DEBUG", readSettings.get("logLevel"));
        assertEquals("jmeter-5.6.3", map(after.get("engine")).get("jmeter"));

        // 再存一次走 update 分支：仍只有一行，值被覆盖
        Map<String, Object> body2 = row("settings", row("connectTimeoutMs", 999, "logLevel", "WARN"));
        new AdvancedSave().handle(ctx(scenarioId, body2));

        assertEquals(1, count("perf_scenario_advanced", scenarioId), "整体替换不该插出第二行");
        assertEquals(1, count("perf_scenario_log", scenarioId));
        Map<String, Object> reread = map(advanced(scenarioId).get("settings"));
        assertEquals(999, ((Number) reread.get("connectTimeoutMs")).intValue());
        assertEquals("WARN", reread.get("logLevel"));
    }

    @Test
    void logLevelOutsideWhitelistFallsBackToDefault() {
        long scenarioId = seedScenario(PROJECT);

        new AdvancedSave().handle(ctx(scenarioId, row("settings", row("logLevel", "BOGUS-CHECK"))));

        assertEquals("ERROR", map(advanced(scenarioId).get("settings")).get("logLevel"),
                "白名单外的日志级别回落 ERROR（不让脏值进库）");
    }

    /**
     * **S-222：选已登记的安装包 → 服务端按包回填版本目录名**。
     *
     * <p>此前场景填的是**自由文本**，与 `engine_pack.version` 零关联——
     * 填错了平台不报错，一路传到执行机才炸「版本目录不存在」。</p>
     */
    @Test
    void selectingPackFillsVersionDirectoryName() {
        long scenarioId = seedScenario(PROJECT);
        long packId = seedPack("jmeter", "apache-jmeter-5.6.3");

        Map<String, Object> body = row("engine", row("jmeterPackId", packId));
        assertEquals(Boolean.TRUE, data(new AdvancedSave().handle(ctx(scenarioId, body))).get("saved"));

        Map<String, Object> engine = map(advanced(scenarioId).get("engine"));
        assertEquals("apache-jmeter-5.6.3", engine.get("jmeter"),
                "选了包 → 从包回填版本目录名（claim 与 agent 靠这个值）");
        assertEquals(packId, ((Number) engine.get("jmeterPackId")).longValue(),
                "pack 引用要存住（界面上能回显选了哪个包）");
    }

    /** 选了不存在的包 → 明确报错（不静默留空：留空会让人以为配好了、实际用执行机默认）。 */
    @Test
    void selectingMissingPackIsRejected() {
        long scenarioId = seedScenario(PROJECT);
        Map<String, Object> body = row("engine", row("jmeterPackId", 999999L));
        Object result = new AdvancedSave().handle(ctx(scenarioId, body));
        assertEquals(1004, codeOf(result), "包不存在 → 1004");
        assertEquals("", map(advanced(scenarioId).get("engine")).get("jmeter"), "没落库");
    }

    @Test
    void domainsSkipRowsWithoutDomain() {
        long scenarioId = seedScenario(PROJECT);

        List<Object> domains = new ArrayList<>();
        domains.add(row("domain", "api.x.com", "ip", "10.0.0.1", "enabled", true));
        domains.add(row("domain", "", "ip", "10.0.0.2"));
        domains.add(row("domain", null, "ip", "10.0.0.3"));
        domains.add(row("domain", "old.x.com", "ip", null, "enabled", false));
        new AdvancedSave().handle(ctx(scenarioId, row("domains", domains)));

        List<?> read = (List<?>) advanced(scenarioId).get("domains");
        assertEquals(2, read.size(), "没有域名的行（空 / null）忽略");
        assertEquals("api.x.com", map(read.get(0)).get("domain"));
        assertEquals(0, ((Number) map(read.get(1)).get("enabled")).intValue(), "enabled=false 落 0（domain.list 原样回整型）");
    }

    @Test
    void csvDataSetsOnlyAcceptFilesOfThisScenario() {
        long scenarioId = seedScenario(PROJECT);
        long otherScenario = seedScenario(PROJECT);
        long mine = insertDataFile(scenarioId, "users.csv");
        long foreign = insertDataFile(otherScenario, "secret.csv");

        List<Object> csvDataSets = new ArrayList<>();
        csvDataSets.add(row("fileId", mine, "split", true, "includeHeader", true));
        csvDataSets.add(row("fileId", foreign, "split", true));
        csvDataSets.add(row("fileId", null));
        csvDataSets.add(row("fileId", 999_999L));
        new AdvancedSave().handle(ctx(scenarioId, row("csvDataSets", csvDataSets)));

        List<?> read = (List<?>) advanced(scenarioId).get("csvDataSets");
        assertEquals(1, read.size(), "别场景的文件与不存在的 id 一律忽略（防越权写入）");
        Map<String, Object> kept = map(read.get(0));
        assertEquals("users.csv", kept.get("filename"));
        assertEquals(Boolean.TRUE, kept.get("split"));
        assertEquals(Boolean.TRUE, kept.get("includeHeader"));
    }

    @Test
    void variablesAreFilteredByKindAndBlankName() {
        long scenarioId = seedScenario(PROJECT);

        Map<String, Object> variables = row(
                "ENV", List.of(row("name", "host", "value", "x.com", "enabled", true),
                        row("name", "", "value", "skip")),
                "JMETER", List.of(row("name", "p1", "value", "v1")),
                "SYSTEM", List.of(row("name", "s1", "value", "v2", "enabled", false)),
                "BOGUS", List.of(row("name", "ghost", "value", "v3")));
        new AdvancedSave().handle(ctx(scenarioId, row("variables", variables)));

        Map<String, Object> read = map(advanced(scenarioId).get("variables"));
        assertEquals(1, ((List<?>) read.get("ENV")).size(), "空名字跳过");
        assertEquals(1, ((List<?>) read.get("JMETER")).size());
        assertEquals(1, ((List<?>) read.get("SYSTEM")).size());
        assertEquals("host", map(((List<?>) read.get("ENV")).get(0)).get("name"));
        assertEquals(Boolean.FALSE, map(((List<?>) read.get("SYSTEM")).get(0)).get("enabled"));
    }

    @Test
    void externalSecretIsStoredAsReferenceNotPlaintext() {
        long scenarioId = seedScenario(PROJECT);

        new AdvancedSave().handle(ctx(scenarioId, row("resultSink",
                row("enabled", true, "sinkType", "INFLUXDB", "secretEnv", "INFLUX_TOKEN", "secret", "should-be-ignored"))));

        String stored = (String) db.one("select secret as s from perf_scenario_result_sink where scenario_id = ?",
                List.of(scenarioId)).get("s");
        assertEquals("env:INFLUX_TOKEN", stored, "给 secretEnv 只存引用，明文被丢弃");
        Map<String, Object> sink = map(advanced(scenarioId).get("resultSink"));
        assertEquals("INFLUX_TOKEN", sink.get("secretEnv"));
        assertEquals("", sink.get("secret"));
    }

    @Test
    void maskSecretKeepsTheStoredValue() {
        long scenarioId = seedScenario(PROJECT);
        db.execute("insert into perf_scenario_result_sink (scenario_id, enabled, sink_type, secret, update_time)"
                + " values (?, 1, 'MYSQL', 'real-pass', '2026-01-01 00:00:00')", List.of(scenarioId));

        new AdvancedSave().handle(ctx(scenarioId, row("resultSink",
                row("enabled", true, "sinkType", "MYSQL", "secret", "******"))));

        String stored = (String) db.one("select secret as s from perf_scenario_result_sink where scenario_id = ?",
                List.of(scenarioId)).get("s");
        assertEquals("real-pass", stored, "前端原样回掩码时要保留库里的真口令，别写成星号");

        // 掩码但库里根本没有过口令 → 存空
        long plain = seedScenario(PROJECT);
        new AdvancedSave().handle(ctx(plain, row("resultSink", row("secret", "******"))));
        String emptyStored = (String) db.one("select secret as s from perf_scenario_result_sink where scenario_id = ?",
                List.of(plain)).get("s");
        assertTrue(emptyStored == null || emptyStored.isEmpty(), "无原值可保留时存空");
    }

    @Test
    void resultSinkTypeOutsideWhitelistFallsBackToMysql() {
        long scenarioId = seedScenario(PROJECT);

        new AdvancedSave().handle(ctx(scenarioId, row("resultSink", row("sinkType", "ORACLE", "enabled", true))));

        assertEquals("MYSQL", map(advanced(scenarioId).get("resultSink")).get("sinkType"),
                "白名单外的数据源类型回落 MYSQL");
    }

    @Test
    void resultSinkDefaultsTableAndColumnsWhenBlank() {
        long scenarioId = seedScenario(PROJECT);

        new AdvancedSave().handle(ctx(scenarioId, row("resultSink", row("sinkType", "MYSQL"))));

        Map<String, Object> sink = map(advanced(scenarioId).get("resultSink"));
        assertEquals("perf_sample", sink.get("table"));
        assertEquals(AdvancedGet.DEFAULT_COLUMNS, sink.get("columns"));
        assertEquals(100, ((Number) sink.get("batchSize")).intValue());
        assertEquals(Boolean.FALSE, sink.get("enabled"));
        assertNull(sink.get("secretEnv"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> advanced(long scenarioId) {
        return data(new AdvancedGet().handle(ctx(scenarioId, new LinkedHashMap<>())));
    }

    private static ScriptContext ctx(long scenarioId, Map<String, Object> body) {
        return ctx(scenarioId, body, PROJECT, TYPE);
    }

    private static ScriptContext ctx(long scenarioId, Map<String, Object> body, Long projectId, String workType) {
        ScriptContext ctx = new ScriptContext(db);
        if (projectId != null) {
            Map<String, Object> project = new LinkedHashMap<>();
            project.put("id", projectId);
            ctx.project = project;
        }
        ctx.workType = workType;
        ctx.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(scenarioId));
        request.pathVars = vars;
        request.body = body;
        ctx.request = request;
        return ctx;
    }

    private static long seedScenario(long projectId) {
        return db.insert("insert into perf_scenario (project_id, work_type, name, is_deleted) values (?, ?, ?, 0)",
                List.of(projectId, TYPE, "冒烟-" + System.nanoTime()));
    }

    /**
     * 种一条**已登记的引擎安装包**（S-222）。
     *
     * <p>场景选版本时引用的就是它——选了就由服务端从它回填版本目录名。</p>
     */
    private static long seedPack(String engineCode, String version) {
        return db.insert("insert into engine_pack (engine_code, version, filename, artifact_id,"
                + " store_key, size_bytes, create_time) values (?, ?, ?, 1, 'k', 0, '2026-11-08')",
                List.of(engineCode, version, version + ".zip"));
    }

    /** 取响应信封里的业务码（0 = 成功）。 */
    private static int codeOf(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    private static long insertDataFile(long scenarioId, String filename) {
        return db.insert("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                + " stored_path, create_time) values (?, ?, ?, 'DATA', ?, ?, '2026-11-05')",
                List.of(PROJECT, TYPE, scenarioId, filename, "store/" + filename));
    }

    private static int count(String table, long scenarioId) {
        return ((Number) db.one("select count(1) as c from " + table + " where scenario_id = ?",
                List.of(scenarioId)).get("c")).intValue();
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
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
