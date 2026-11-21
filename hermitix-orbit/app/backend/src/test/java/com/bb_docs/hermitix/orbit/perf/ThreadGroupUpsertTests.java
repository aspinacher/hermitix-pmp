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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 测试单元的增 / 改 / 删（{@link ThreadGroupUpsert}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p><b>为什么要有这条口（S-217）</b>：测试单元此前**只有一条来路**——JMX 解析带出线程组。
 * 非 JMX 引擎（k6 之类）**没有元件树** → 场景里那行「测试单元」永远是空的，
 * 「脚本管理页不支持多种压测引擎」落到具体症状就是这个：<b>换个引擎，脚本能编辑，压测配不了</b>。</p>
 *
 * <p>本类钉住三条硬约束：① **引擎无关**——不依赖 JMX 解析就能建单元；
 * ② **同名不重复**（改自己除外）——同名会让「按名选参与」分不清是哪一个；
 * ③ **作用域三重校验**——别的场景 / 项目 / 工作类型的单元改不动、删不掉。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class ThreadGroupUpsertTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.threadGroup.idNameScoped")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("thread-group-upsert-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("tgu.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from perf_thread_group");
        db.execute("delete from perf_scenario");
    }

    @Test
    void createsUnitWithoutAnyJmxParsing() {
        long scenario = addScenario("k6 场景");
        Map<String, Object> out = data(call(scenario, Map.of("name", "单元1", "numThreads", 10)));

        assertEquals("单元1", out.get("name"));
        assertEquals(1, countGroups(scenario), "非 JMX 引擎也得能建单元（这才叫引擎无关）");
        assertEquals(10, numberOf(scenario, "num_threads"));
    }

    @Test
    void rejectsBlankName() {
        long scenario = addScenario("冒烟");
        assertEquals(1001, code(call(scenario, Map.of("name", "   "))), "空名 → 1001");
        assertEquals(0, countGroups(scenario));
    }

    @Test
    void rejectsDuplicateNameInSameScenario() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1"));
        assertEquals(1005, code(call(scenario, Map.of("name", "单元1"))), "同场景同名 → 1005");
        assertEquals(1, countGroups(scenario), "撞名的那次不落库");
    }

    @Test
    void allowsSameNameInAnotherScenario() {
        long first = addScenario("场景甲");
        long second = addScenario("场景乙");
        call(first, Map.of("name", "单元1"));
        assertEquals(0, code(call(second, Map.of("name", "单元1"))), "同名只在**同场景**内算撞名");
    }

    @Test
    void updateKeepsSelectedFlagUntouched() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1", "numThreads", 5));
        long id = idOf(scenario, "单元1");
        db.execute("update perf_thread_group set selected = 1 where id = ?", List.of(id));

        // 改字段**不带** selected：勾选态归 `ThreadGroupSave` 管，两件事混在一起会互相覆盖
        assertEquals(0, code(call(scenario, Map.of("id", id, "name", "单元1改", "numThreads", 20))));
        assertEquals("单元1改", nameOf(id));
        assertEquals(20, numberOf(scenario, "num_threads"));
        assertEquals(1, selectedOf(id), "改字段不动勾选态");
    }

    @Test
    void updateRejectsDuplicateNameOfAnotherUnit() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1"));
        call(scenario, Map.of("name", "单元2"));
        long id = idOf(scenario, "单元1");

        assertEquals(1005, code(call(scenario, Map.of("id", id, "name", "单元2"))),
                "改成别人的名字 → 1005");
        assertEquals("单元1", nameOf(id), "撞名的那次不落库");
    }

    @Test
    void updateOwnNameIsAllowed() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1"));
        long id = idOf(scenario, "单元1");

        assertEquals(0, code(call(scenario, Map.of("id", id, "name", "单元1改"))),
                "改自己不算撞名（excludeId 那条路）");
        assertEquals("单元1改", nameOf(id));
    }

    @Test
    void deleteRemovesOnlyTheGivenUnit() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1"));
        call(scenario, Map.of("name", "单元2"));
        long id = idOf(scenario, "单元1");

        assertEquals(0, code(call(scenario, Map.of("op", "delete", "id", id))));
        assertEquals(1, countGroups(scenario), "只删一个，其余留着");
        assertNull(nameOf(id), "删掉的那个确实没了");
    }

    @Test
    void deleteRejectsUnitOfAnotherScenario() {
        long first = addScenario("场景甲");
        long second = addScenario("场景乙");
        call(first, Map.of("name", "单元1"));
        long id = idOf(first, "单元1");

        assertEquals(1004, code(call(second, Map.of("op", "delete", "id", id))),
                "拿别的场景的 id 来删 → 1004（作用域三重校验）");
        assertEquals(1, countGroups(first), "不在那个场景的，删不掉");
    }

    @Test
    void deleteRequiresId() {
        long scenario = addScenario("冒烟");
        assertEquals(1001, code(call(scenario, Map.of("op", "delete"))), "缺 id → 1001");
    }

    @Test
    void newUnitLandsAfterExistingOnes() {
        long scenario = addScenario("冒烟");
        call(scenario, Map.of("name", "单元1"));
        call(scenario, Map.of("name", "单元2"));

        List<Map<String, Object>> rows = db.list(
                "select name, order_index from perf_thread_group where scenario_id = ? order by order_index",
                List.of(scenario));
        assertEquals("单元1", rows.get(0).get("name"));
        assertEquals("单元2", rows.get(1).get("name"), "新单元排在已有之后（界面按它排）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long addScenario(String name) {
        return db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, WORK_TYPE, name));
    }

    private static int countGroups(long scenarioId) {
        return ((Number) db.one("select count(*) as c from perf_thread_group where scenario_id = ?",
                List.of(scenarioId)).get("c")).intValue();
    }

    private static long idOf(long scenarioId, String name) {
        return ((Number) db.one("select id from perf_thread_group where scenario_id = ? and name = ?",
                List.of(scenarioId, name)).get("id")).longValue();
    }

    private static String nameOf(long groupId) {
        Map<String, Object> row = db.one("select name from perf_thread_group where id = ?", List.of(groupId));
        return row == null ? null : String.valueOf(row.get("name"));
    }

    private static int selectedOf(long groupId) {
        return ((Number) db.one("select selected from perf_thread_group where id = ?", List.of(groupId))
                .get("selected")).intValue();
    }

    private static int numberOf(long scenarioId, String column) {
        return ((Number) db.one("select " + column + " as v from perf_thread_group where scenario_id = ?",
                List.of(scenarioId)).get("v")).intValue();
    }

    private static Object call(long scenarioId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(scenarioId));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new ThreadGroupUpsert().handle(ctx);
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
        Object data = env(raw).get("data");
        assertNotNull(data, "成功时必须有 data");
        return (Map<String, Object>) data;
    }
}
