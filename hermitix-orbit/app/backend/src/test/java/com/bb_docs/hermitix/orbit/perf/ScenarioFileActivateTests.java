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
 * 启用某个 JMX 文件为**当前场景脚本**（{@link ScenarioFileActivate}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住「启用＝追加一版脚本版本 + 把场景 {@code script_path} 指过去（不复制文件）」——
 * 场景 / 文件不存在 1004、非 JMX 1001、首启用落 v1 并把指针指向文件、再启用版本递增、无用户时 creator 落 null。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScenarioFileActivateTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 66L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scriptVersion.maxVersion")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-activate-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("activate.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void reseed() {
        for (String table : List.of("perf_scenario", "perf_scenario_file", "perf_script_version")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '场景')",
                List.of(SCENARIO, PROJECT, TYPE));
    }

    private static long addFile(long id, String kind, String name, String storedPath) {
        db.execute("insert into perf_scenario_file (id, project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, ?, ?, ?, ?, 1, 'alice', '2026-01-01 00:00:00')",
                List.of(id, PROJECT, TYPE, SCENARIO, kind, name, storedPath));
        return id;
    }

    private static Object run(long scenarioId, long fileId, boolean withUser) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        if (withUser) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("username", "alice");
            ctx.user = user;
        }
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(scenarioId));
        vars.put("fileId", String.valueOf(fileId));
        request.pathVars = vars;
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return new ScenarioFileActivate().handle(ctx);
    }

    @Test
    void missingScenarioOrFileRejected() {
        long file = addFile(100L, "JMX", "a.jmx", "s/a.jmx");
        assertEquals(1004, code(run(999L, file, true)), "场景不存在");
        assertEquals(1004, code(run(SCENARIO, 999999L, true)), "文件不存在");
    }

    @Test
    void nonJmxFileRejected() {
        long data = addFile(100L, "DATA", "d.csv", "s/d.csv");
        assertEquals(1001, code(run(SCENARIO, data, true)), "只有 JMX 能启用");
    }

    @Test
    void firstActivateCreatesVersion1AndPointsScenario() {
        long file = addFile(100L, "JMX", "a.jmx", "store/a.jmx");

        Map<String, Object> data = data(run(SCENARIO, file, true));
        assertEquals(1, ((Number) data.get("version")).intValue());
        assertEquals("a.jmx", data.get("filename"));

        Map<String, Object> row = db.one("select version, filename, stored_path as sp, note, creator"
                + " from perf_script_version where scenario_id = ?", List.of(SCENARIO));
        assertEquals(1, ((Number) row.get("version")).intValue());
        assertEquals("store/a.jmx", String.valueOf(row.get("sp")), "版本直接引用原文件、不复制");
        assertEquals("启用该场景", String.valueOf(row.get("note")));
        assertEquals("alice", String.valueOf(row.get("creator")));

        assertEquals("store/a.jmx", String.valueOf(db.one(
                "select script_path as p from perf_scenario where id = ?", List.of(SCENARIO)).get("p")),
                "场景 script_path 指向该文件");
    }

    @Test
    void secondActivateIncrementsVersion() {
        long a = addFile(100L, "JMX", "a.jmx", "store/a.jmx");
        long b = addFile(101L, "JMX", "b.jmx", "store/b.jmx");
        run(SCENARIO, a, true);

        Map<String, Object> data = data(run(SCENARIO, b, true));
        assertEquals(2, ((Number) data.get("version")).intValue(), "再启用版本递增");
        assertEquals("store/b.jmx", String.valueOf(db.one(
                "select script_path as p from perf_scenario where id = ?", List.of(SCENARIO)).get("p")),
                "指针改指后一个文件");
    }

    @Test
    void noUserLeavesCreatorNull() {
        long file = addFile(100L, "JMX", "a.jmx", "store/a.jmx");
        assertEquals(0, code(run(SCENARIO, file, false)));
        assertNull(db.one("select creator from perf_script_version where scenario_id = ?", List.of(SCENARIO))
                .get("creator"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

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
