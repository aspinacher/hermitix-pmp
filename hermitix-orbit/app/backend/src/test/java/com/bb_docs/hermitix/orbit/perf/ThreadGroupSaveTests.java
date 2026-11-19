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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 线程组勾选（{@link ThreadGroupSave}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉「名单里的参与、其余不参与」的整表替换语义：名单**去重去空**、非列表入参当空处理、
 * 该场景**还没解析出任何线程组**时报错（1004，而不是假装改成功了）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ThreadGroupSaveTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.threadGroup.idNameScoped")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("thread-group-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("tg.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from perf_thread_group");
        db.execute("delete from perf_scenario");
    }

    @Test
    void rejectsScenarioWithoutGroups() {
        long scenario = addScenario("空场景");
        assertEquals(1004, code(call(scenario, Map.of("selected", List.of("A")))),
                "还没解析出线程组 → 1004（不假装改成功）");
    }

    @Test
    void marksSelectedAndClearsRest() {
        long scenario = addScenario("冒烟");
        long a = addGroup(scenario, "A");
        long b = addGroup(scenario, "B");
        long c = addGroup(scenario, "C");

        Map<String, Object> out = data(call(scenario, Map.of("selected", List.of("A", "C"))));
        assertEquals(List.of("A", "C"), out.get("selected"));
        assertEquals(1, selectedOf(a));
        assertEquals(0, selectedOf(b), "没在名单里的置为不参与");
        assertEquals(1, selectedOf(c));
    }

    @Test
    void ignoresBlankAndDuplicateNames() {
        long scenario = addScenario("冒烟");
        long a = addGroup(scenario, "A");
        addGroup(scenario, "B");

        List<Object> raw = new ArrayList<>();
        raw.add("A");
        raw.add("A");
        raw.add("");
        raw.add(null);
        Map<String, Object> out = data(call(scenario, Map.of("selected", raw)));
        assertEquals(List.of("A"), out.get("selected"), "去重去空");
        assertEquals(1, selectedOf(a));
    }

    @Test
    void nonListSelectionClearsAll() {
        long scenario = addScenario("冒烟");
        long a = addGroup(scenario, "A");

        assertEquals(List.of(), data(call(scenario, Map.of("selected", "A"))).get("selected"),
                "非列表入参当空处理");
        assertEquals(0, selectedOf(a), "全不参与");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int selectedOf(long groupId) {
        return ((Number) db.one("select selected from perf_thread_group where id = ?", List.of(groupId))
                .get("selected")).intValue();
    }

    private static long addScenario(String name) {
        return db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, WORK_TYPE, name));
    }

    private static long addGroup(long scenarioId, String name) {
        return db.insert("insert into perf_thread_group (scenario_id, name, selected, order_index)"
                + " values (?, ?, 1, 0)", List.of(scenarioId, name));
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
        return new ThreadGroupSave().handle(ctx);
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
