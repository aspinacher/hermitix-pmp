package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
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
 * 复制场景（{@link ScenarioDuplicate}，S-102）：真 SQLite + 真 SQL 目录 + 真本地 FileStore，直调 handler。
 *
 * <p>钉住：场景不存在 1004；新名「原名 副本」、撞名自动加序号；配置表整体拷（`insert-select`）；
 * **当前生效脚本会拷**成新场景 v1（走工作副本口径）；没脚本时不落版本行。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScenarioDuplicateTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SRC = 66L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.duplicate.nameExists")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("scenario-dup-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("dup.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("store").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void reseed() {
        for (String table : List.of("perf_scenario", "perf_scenario_log", "perf_script_version",
                "perf_scenario_active_script", "perf_scenario_script_draft")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into perf_scenario (id, project_id, work_type, name, engine) values (?, ?, ?, '压测场景', 'jmeter')",
                List.of(SRC, PROJECT, TYPE));
        db.execute("insert into perf_scenario_log (scenario_id, log_level, update_time) values (?, 'DEBUG', 'x')",
                List.of(SRC));
    }

    private static Object run(long srcId) {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(srcId));
        request.pathVars = vars;
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return new ScenarioDuplicate().handle(ctx);
    }

    @Test
    void missingScenarioRejected() {
        assertEquals(1004, code(run(999L)));
    }

    @Test
    void duplicateCopiesConfigAndSuffixesName() {
        long newId = dataId(run(SRC));
        assertEquals("压测场景 副本", nameOf(newId), "新名＝原名 副本");
        assertEquals(1, count("select count(*) as c from perf_scenario_log where scenario_id = ?", newId),
                "配置表整体拷到新场景");
        assertEquals("DEBUG", String.valueOf(db.one(
                "select log_level as l from perf_scenario_log where scenario_id = ?", List.of(newId)).get("l")));
        assertEquals(0, count("select count(*) as c from perf_script_version where scenario_id = ?", newId),
                "没脚本 → 不落版本行");
    }

    @Test
    void nameCollisionGetsNumericSuffix() {
        long first = dataId(run(SRC));
        long second = dataId(run(SRC));
        assertEquals("压测场景 副本", nameOf(first));
        assertNotEqualsNames(first, second);
        assertEquals("压测场景 副本 2", nameOf(second), "撞名自动加序号");
    }

    @Test
    void duplicateCopiesActiveScriptAsV1() {
        db.execute("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, 'plan.jmx', '<jmx/>', 'x')", List.of(SRC));

        long newId = dataId(run(SRC));
        Map<String, Object> row = db.one("select version, filename, note from perf_script_version where scenario_id = ?",
                List.of(newId));
        assertEquals(1, ((Number) row.get("version")).intValue(), "当前脚本拷成新场景 v1");
        assertEquals("plan.jmx", String.valueOf(row.get("filename")));
        assertTrue(String.valueOf(row.get("note")).contains("#" + SRC), "note 记源场景号");
        assertEquals(1, count("select count(*) as c from perf_scenario_active_script where scenario_id = ?", newId),
                "生效指针也落到新场景");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static String nameOf(long id) {
        return String.valueOf(db.one("select name from perf_scenario where id = ?", List.of(id)).get("name"));
    }

    private static void assertNotEqualsNames(long a, long b) {
        assertTrue(!nameOf(a).equals(nameOf(b)), "两次复制名不应相同");
    }

    private static int count(String sql, long scenarioId) {
        return ((Number) db.one(sql, List.of(scenarioId)).get("c")).intValue();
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

    private static long dataId(Object raw) {
        return ((Number) data(raw).get("id")).longValue();
    }
}
