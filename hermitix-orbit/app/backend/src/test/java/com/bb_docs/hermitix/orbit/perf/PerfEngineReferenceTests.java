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
 * **「引擎 ↔ 场景/脚本」这条引用**（S-234 P4）——从**自由文本**变成**真关系**。
 *
 * <p>钉住四件事：</p>
 * <ol>
 *   <li>场景填**不存在的引擎** ⇒ 1001（保存时拦住，不再留到执行机才炸）；</li>
 *   <li>**脚本行**填不存在的引擎 ⇒ 1001（此前**只有场景那层校验**，脚本行能填错）；</li>
 *   <li>**测试单元**填不存在的引擎 ⇒ 1001（同上，第三层此前也没管）；</li>
 *   <li>新建脚本**不填引擎 ⇒ 存 null**（此前写死 {@code "jmeter"} 兜底 ⇒
 *       「看着像有值、实则没有」，还与场景那层的口径不一致）。</li>
 * </ol>
 *
 * <p><b>为什么这条重要</b>：引擎 code 认不出时 {@code PerfSupport.engineScriptFormat}
 * **回落 {@code jmx"}** ⇒ 拿 JMeter 去跑非 JMX 脚本 ⇒ 失败发生在执行机上，
 * 离「填错」的那一刻很远。</p>
 */
class PerfEngineReferenceTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scene.detail")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("engine-ref-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("engine.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        for (String table : List.of("perf_orch_scene", "perf_plan_step_group", "perf_plan_step",
                "perf_plan_group", "perf_scenario", "engine_registry", "perf_monitor_topology")) {
            db.execute("delete from " + table);
        }
        // 引擎清单里放两个真引擎（jmeter / k6）——测试「填不存在的」才有意义
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('jmeter', 'JMeter', 'jmx', 'xml', 'jmx', 1, 0, 0)");
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('k6', 'k6', 'k6', 'javascript', 'js', 0, 1, 0)");
    }

    // ── ① 场景层 ────────────────────────────────────────────────────────

    @Test
    void sceneRejectsUnknownEngine() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "场景A");
        body.put("engine", "不存在的引擎");
        body.put("scripts", List.of());
        assertEquals(1001, code(call("POST", body)), "场景填不存在的引擎 → 1001（保存时拦住）");
    }

    // ── ② 脚本行层 ──────────────────────────────────────────────────────

    @Test
    void scriptRowRejectsUnknownEngine() {
        Map<String, Object> script = new LinkedHashMap<>();
        script.put("scenarioId", seedScenario());
        script.put("engine", "不存在的引擎");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "场景B");
        body.put("scripts", List.of(script));
        assertEquals(1001, code(call("POST", body)),
                "**脚本行**填不存在的引擎 → 1001（此前只有场景那层校验，这一层能填错）");
    }

    // ── ③ 测试单元层 ────────────────────────────────────────────────────

    @Test
    void testUnitRejectsUnknownEngine() {
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("groupName", "单元1");
        unit.put("engine", "不存在的引擎");

        Map<String, Object> script = new LinkedHashMap<>();
        script.put("scenarioId", seedScenario());
        script.put("groups", List.of(unit));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "场景C");
        body.put("scripts", List.of(script));
        assertEquals(1001, code(call("POST", body)),
                "**测试单元**填不存在的引擎 → 1001（第三层此前也没人管）");
    }

    // ── ④ 不填引擎 ⇒ 存 null（不再写死 jmeter）──────────────────────────

    @Test
    void newScenarioWithoutEngineStoresNull() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "脚本D");
        Object created = call("POST", "/scenarios", body);
        assertEquals(0, code(created), "新建应成功");

        Object id = ((Map<?, ?>) ((Map<?, ?>) created).get("data")).get("id");
        Map<String, Object> row = db.one("select engine from perf_scenario where id = ?", List.of(id));
        assertNotNull(row, "行应存在");
        assertNull(row.get("engine"),
                "**不填引擎 ⇒ 存 null**（此前写死 'jmeter' 兜底 ⇒ 看着像有值、实则没有）");
    }

    // ── ⑤ 能力集覆盖（S-234 P4 / S-229 ②）────────────────────────────

    /**
     * **场景可覆盖引擎的能力集**——「引擎默认 + 场景覆盖」口径。
     * <p>此前是**引擎一刀切**（高级配置块该显哪些完全由 {@code engine_registry.capabilities} 决定）
     * <p>此前是**引擎一刀切**（高级配置块该显哪些完全由 {@code perf_engine.capabilities} 决定）
     * ⇒ 管理员改一下引擎的能力集，**所有用它的场景界面都跟着变**。
     * 现在：场景存一份覆盖集，**空 = 继承引擎**（存量行为不变），非空 = 以场景为准。</p>
     */
    @Test
    void scenarioCanOverrideEngineCapabilities() {
        long scenarioId = seedScenario();
        // 引擎默认能力集 = listeners
        db.execute("update engine_registry set capabilities = 'listeners' where code = 'jmeter'");

        // **不覆盖** ⇒ 空
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settings", new LinkedHashMap<>(Map.of("capOverrides", List.of())));
        Object saved = callAdvanced(scenarioId, body);
        assertEquals(0, code(saved), "保存应成功");

        Map<String, Object> row = db.one("select cap_overrides as caps from perf_scenario_advanced"
                + " where scenario_id = ?", List.of(scenarioId));
        assertNotNull(row, "高级配置行应存在");
        assertEquals("", String.valueOf(row.get("caps")),
                "**不覆盖 ⇒ 存空**（继承引擎默认）");

        // **覆盖** ⇒ 存下场景自己的集合
        Map<String, Object> body2 = new LinkedHashMap<>();
        body2.put("settings", new LinkedHashMap<>(Map.of("capOverrides", List.of("listeners", "sink"))));
        assertEquals(0, code(callAdvanced(scenarioId, body2)), "覆盖保存应成功");

        Map<String, Object> row2 = db.one("select cap_overrides as caps from perf_scenario_advanced"
                + " where scenario_id = ?", List.of(scenarioId));
        assertEquals("listeners,sink", String.valueOf(row2.get("caps")),
                "**覆盖集按逗号分隔存**（与 engine_registry.capabilities 同一形态）");
    }

    /** 走高级配置保存口。 */
    private Object callAdvanced(long scenarioId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 1L);
        ctx.project = project;
        ctx.workType = "performance";
        ctx.user = Map.of("username", "tester");
        ctx.request = new ServerRequest();
        ctx.request.method = "PUT";
        ctx.request.path = "/api/v1/projects/1/performance/scenarios/" + scenarioId + "/advanced";
        ctx.request.pathVars = new LinkedHashMap<>();
        ctx.request.pathVars.put("id", String.valueOf(scenarioId));
        ctx.request.body = body;
        return new AdvancedSave().handle(ctx);
    }

    /** 造一个脚本行可引用的脚本（perf_scenario.id）。 */
    private long seedScenario() {
        // **参数化**（不把值拼进 SQL）：`||` 在 MySQL 里是逻辑或而非字符串连接——
        // 拼进 SQL 的写法换个方言就坏（那条既有教训）。
        return db.insert("insert into perf_scenario (project_id, work_type, name, creator)"
                + " values (?, ?, ?, ?)",
                List.of(1L, "performance", "脚本-" + System.nanoTime(), "tester"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private Object call(String method, Map<String, Object> body) {
        return call(method, "/scenes", body);
    }

    private Object call(String method, String path, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 1L);
        ctx.project = project;
        ctx.workType = "performance";
        ctx.user = Map.of("username", "tester");
        ctx.request = new ServerRequest();
        ctx.request.method = method;
        ctx.request.path = "/api/v1/projects/1/performance" + path;
        ctx.request.body = body;
        if (path.startsWith("/scenes")) {
            return new PerfSceneHandler().handle(ctx);
        }
        return new ScenarioCreate().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static int code(Object envelope) {
        Object code = ((Map<String, Object>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
