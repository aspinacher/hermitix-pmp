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
 * 场景文件启用状态（{@link ScenarioFileState}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉「已存在文件」对话框的勾选语义：名单里的文件置**启用**、本场景**其余**置停用，
 * 且**只作用于本场景**（别的场景的文件一律不碰——越权防线）；非数字 id 静默忽略；空名单＝全停用。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScenarioFileStateTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.idsInScenario")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("scenario-file-state-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("state.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from perf_file_state");
        db.execute("delete from perf_scenario_file");
        db.execute("delete from perf_scenario");
    }

    @Test
    void rejectsMissingScenario() {
        assertEquals(1004, code(call(999999L, Map.of("enabledFileIds", List.of()))));
    }

    @Test
    void enablesSelectedAndDisablesRest() {
        long scenario = addScenario("冒烟");
        long f1 = addFile(scenario, "a.jmx");
        long f2 = addFile(scenario, "b.jmx");
        long f3 = addFile(scenario, "c.jmx");

        Map<String, Object> out = data(call(scenario, Map.of("enabledFileIds", List.of(f1, f3))));
        assertEquals(2, ((Number) out.get("enabled")).intValue());
        assertEquals(1, enabledOf(f1));
        assertEquals(0, enabledOf(f2), "没选中的置停用");
        assertEquals(1, enabledOf(f3));
    }

    @Test
    void emptySelectionDisablesAll() {
        long scenario = addScenario("冒烟");
        long f1 = addFile(scenario, "a.jmx");
        addFile(scenario, "b.jmx");

        assertEquals(0, ((Number) data(call(scenario, Map.of("enabledFileIds", List.of()))).get("enabled")).intValue());
        assertEquals(0, enabledOf(f1));
    }

    @Test
    void ignoresNonNumericIdsAndDoesNotTouchOtherScenario() {
        long scenario = addScenario("本场景");
        long mine = addFile(scenario, "a.jmx");
        long other = addScenario("别的场景");
        long theirs = addFile(other, "x.jmx");

        Map<String, Object> out = data(call(scenario, Map.of("enabledFileIds", List.of("abc", mine))));
        assertEquals(1, ((Number) out.get("enabled")).intValue(), "非数字 id 被忽略");
        assertEquals(1, enabledOf(mine));
        assertNull(db.one("select enabled from perf_file_state where file_id = ?", List.of(theirs)),
                "别的场景的文件一律不碰");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int enabledOf(long fileId) {
        return ((Number) db.one("select enabled from perf_file_state where file_id = ?", List.of(fileId))
                .get("enabled")).intValue();
    }

    private static long addScenario(String name) {
        return db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, WORK_TYPE, name));
    }

    private static long addFile(long scenarioId, String filename) {
        return db.insert("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                + " stored_path) values (?, ?, ?, 'JMX', ?, ?)",
                List.of(PROJECT, WORK_TYPE, scenarioId, filename, "store/" + filename));
    }

    private static Object call(long scenarioId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(scenarioId));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new ScenarioFileState().handle(ctx);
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
}
