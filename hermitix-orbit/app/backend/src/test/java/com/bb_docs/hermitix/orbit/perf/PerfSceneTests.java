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
 * **测试场景**（S-160）：{@link PerfSceneHandler} 的建 / 查 / 整体替换 / 删 + {@link PerfSceneScripts}
 * 的脚本行写入（先清后插）。
 *
 * <p>钉住四条口径：① 建场景一次把脚本行与线程组都落下来；② `parallel` 出参是**布尔**（库里存 0/1）；
 * ③ 替换是**先清后插**（不留旧行）；④ **被编排引用则禁删**（1007）——不可逆动作要挡。</p>
 */
class PerfSceneTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;
    private static int seq = 0;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scene.detail")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        // P5/S-215 池合并：池校验（pool.idExists）读 ops_pool → ops 的 schema 与 SQL 目录也要装
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("scene-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("scene.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
                "perf_group_pressure", "perf_plan_group", "perf_scenario", "perf_monitor_topology")) {
            db.execute("delete from " + table);
        }
    }

    private static ScriptContext ctx(String method, Long id, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        context.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        request.method = method;
        // 有 id 的走「/perf-scenes/{id}」形态（handler 按「路径以数字结尾」分流 详情/替换）
        request.path = id == null ? "/api/v1/perf-scenes" : "/api/v1/perf-scenes/" + id;
        Map<String, String> vars = new LinkedHashMap<>();
        if (id != null) {
            vars.put("id", String.valueOf(id));
        }
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    private static long seedScenario() {
        return db.insert("insert into perf_scenario (project_id, work_type, name) values (?, ?, ?)",
                List.of(PROJECT, TYPE, "脚本" + (++seq)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listDataOf(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static long createScene(String name, List<?> scripts) {
        return createScene(name, scripts, null);
    }

    private static long createScene(String name, List<?> scripts, Long monitorNodeId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("description", "说明");
        body.put("scriptParallel", true);
        body.put("scripts", scripts);
        if (monitorNodeId != null) {
            body.put("monitorNodeId", monitorNodeId);
        }
        Object created = new PerfSceneHandler().handle(ctx("POST", null, body));
        return ((Number) dataOf(created).get("id")).longValue();
    }

    /** 播一个监控拓扑节点（S-198）：直接落库——本测试只关心「场景按 id 绑定」这一侧。 */
    private static long seedMonitorNode(String name) {
        return db.insert("insert into perf_monitor_topology (project_id, work_type, parent_id, kind, name)"
                + " values (?, ?, null, 'SYSTEM', ?)", List.of(PROJECT, TYPE, name));
    }

    private static List<Map<String, Object>> scriptsOf(Object detailEnvelope) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> scripts = (List<Map<String, Object>>) dataOf(detailEnvelope).get("scripts");
        return scripts;
    }

    private static Map<String, Object> unit(String name, int users) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("groupName", name);
        group.put("users", users);
        group.put("mode", "iteration");
        group.put("loops", 5);
        return group;
    }

    private static Map<String, Object> script(long scenarioId, boolean parallel, List<?> groups) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("scenarioId", scenarioId);
        row.put("parallel", parallel);
        row.put("engine", "k6");
        row.put("delaySec", 2);
        row.put("groups", groups);
        return row;
    }

    @Test
    void createRequiresName() {
        assertEquals(1001, codeOf(new PerfSceneHandler().handle(ctx("POST", null, Map.of()))));
    }

    @Test
    void createLandsSceneAndScripts() {
        long scenarioId = seedScenario();
        long sceneId = createScene("场景A", List.of(script(scenarioId, true, List.of(unit("主压", 10)))));

        Map<String, Object> detail = dataOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null)));
        assertEquals("场景A", detail.get("name"));
        assertEquals(1, ((Number) detail.get("scriptParallel")).intValue());

        List<Map<String, Object>> scripts = scriptsOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null)));
        assertEquals(1, scripts.size());
        assertEquals(scenarioId, ((Number) scripts.get(0).get("scenarioId")).longValue());
        assertEquals(Boolean.TRUE, scripts.get(0).get("parallel"), "parallel 出参是布尔，库里是 0/1");
        assertEquals("k6", scripts.get(0).get("engine"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) scripts.get(0).get("groups");
        assertEquals(1, groups.size());
        assertEquals("主压", groups.get(0).get("groupName"));
        assertEquals(10, ((Number) groups.get(0).get("users")).intValue());
    }

    @Test
    void listCarriesScriptCount() {
        long scenarioId = seedScenario();
        createScene("场景B", List.of(script(scenarioId, false, List.of())));
        List<Map<String, Object>> rows = listDataOf(new PerfSceneHandler().handle(ctx("GET", null, null)));
        assertEquals(1, rows.size());
        assertEquals(1, ((Number) rows.get(0).get("scriptCount")).intValue());
    }

    @Test
    void saveReplacesScriptsInPlace() {
        long scenarioId = seedScenario();
        long sceneId = createScene("场景C", List.of(script(scenarioId, true, List.of())));
        assertEquals(1, scriptsOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null))).size());

        // 替换成两条 → 先清后插，不留旧行
        Map<String, Object> two = new LinkedHashMap<>();
        two.put("name", "场景C-改");
        two.put("scripts", List.of(script(scenarioId, false, List.of()), script(scenarioId, true, List.of())));
        new PerfSceneHandler().handle(ctx("PUT", sceneId, two));
        assertEquals(2, scriptsOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null))).size());

        // 再替换成一条 → 只剩一条
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("name", "场景C-再改");
        one.put("scripts", List.of(script(scenarioId, true, List.of())));
        new PerfSceneHandler().handle(ctx("PUT", sceneId, one));
        List<Map<String, Object>> scripts = scriptsOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null)));
        assertEquals(1, scripts.size());
        assertEquals(Boolean.TRUE, scripts.get(0).get("parallel"));
    }

    @Test
    void saveUnknownSceneRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "x");
        assertEquals(1004, codeOf(new PerfSceneHandler().handle(ctx("PUT", 999999L, body))));
    }

    @Test
    void removeBlockedWhenReferencedThenAllowed() {
        long scenarioId = seedScenario();
        long sceneId = createScene("场景D", List.of(script(scenarioId, true, List.of())));

        // 造一条编排引用它
        long planId = db.insert("insert into perf_plan (project_id, work_type, name, trigger_type, create_time)"
                + " values (?, ?, '编排X', 'MANUAL', '2026-11-04')", List.of(PROJECT, TYPE));
        db.execute("insert into perf_orch_scene (plan_id, group_id, order_index, mode, wait_sec)"
                + " values (?, ?, 0, 'SERIAL', 0)", List.of(planId, sceneId));

        assertEquals(1007, codeOf(new PerfSceneHandler().handle(ctx("DELETE", sceneId, null))),
                "被编排引用则禁删");

        db.execute("delete from perf_orch_scene where group_id = ?", List.of(sceneId));
        assertEquals(0, codeOf(new PerfSceneHandler().handle(ctx("DELETE", sceneId, null))));
        assertNull(db.one("select id from perf_plan_group where id = ?", List.of(sceneId)));
    }

    @Test
    void removeUnknownSceneRejected() {
        assertEquals(1004, codeOf(new PerfSceneHandler().handle(ctx("DELETE", 999999L, null))));
    }

    @Test
    void groupsWrittenThroughToGroupPressure() {
        long scenarioId = seedScenario();
        long sceneId = createScene("场景E", List.of(script(scenarioId, true, List.of(unit("压测组", 20)))));
        Map<String, Object> pressure = db.one(
                "select group_name as \"groupName\", users from perf_group_pressure where scenario_id = ?",
                List.of(scenarioId));
        assertTrue(pressure != null, "单元压力参数写穿到脚本（场景设计是唯一编辑处）");
        assertEquals("压测组", pressure.get("groupName"));
        assertEquals(20, ((Number) pressure.get("users")).intValue());
        // 详情里的线程组也落了
        assertTrue(sceneId > 0);
    }

    /** 场景绑定监控拓扑节点（S-198）：建时带上节点 id → 详情与列表都回**同一个 id**。 */
    @Test
    void bindsMonitorNodeById() {
        long nodeId = seedMonitorNode("核心系统");
        long sceneId = createScene("场景M", List.of(), nodeId);
        assertEquals(nodeId, ((Number) dataOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null)))
                .get("monitorNodeId")).longValue());
        assertEquals(nodeId, ((Number) listDataOf(new PerfSceneHandler().handle(ctx("GET", null, null)))
                .get(0).get("monitorNodeId")).longValue(), "列表也带监控节点 id");
    }

    /** 绑定必须指向**本工作空间内的真实节点**（防悬空）；不带该字段即解绑。 */
    @Test
    void monitorNodeValidatedAndUnbindable() {
        Map<String, Object> bogus = new LinkedHashMap<>();
        bogus.put("name", "场景X");
        bogus.put("monitorNodeId", 999999);
        bogus.put("scripts", List.of());
        assertEquals(1004, codeOf(new PerfSceneHandler().handle(ctx("POST", null, bogus))),
                "绑不存在的节点 → 1004");

        long nodeId = seedMonitorNode("核心系统");
        long sceneId = createScene("场景N", List.of(), nodeId);
        assertEquals(nodeId, ((Number) dataOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null)))
                .get("monitorNodeId")).longValue());

        Map<String, Object> unbind = new LinkedHashMap<>();
        unbind.put("name", "场景N");
        unbind.put("scripts", List.of());
        new PerfSceneHandler().handle(ctx("PUT", sceneId, unbind));
        assertNull(dataOf(new PerfSceneHandler().handle(ctx("GET", sceneId, null))).get("monitorNodeId"),
                "不带 monitorNodeId 即解绑");
    }

    // ── S-234 P0：引擎与资源池的引用校验 ────────────────────────────────

    /**
     * **引擎必须是真引擎**（S-234 P0）。
     *
     * <p>此前 {@code perf_plan_group.engine} 是**自由文本**：填错不报错，
     * 一路带到执行机才炸——{@code PerfSupport.engineScriptFormat} 查不到就回落 {@code "jmx"}
     * ⇒ 拿 JMeter 去跑非 JMX 脚本。</p>
     */
    @Test
    void engineValidatedAgainstEngineCatalog() {
        Map<String, Object> bogus = new LinkedHashMap<>();
        bogus.put("name", "场景E1");
        bogus.put("engine", "不存在的引擎");
        bogus.put("scripts", List.of());
        assertEquals(1001, codeOf(new PerfSceneHandler().handle(ctx("POST", null, bogus))),
                "填不存在的引擎 → 明确报错（不再留到执行机才炸）");

        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('k6', 'k6', 'k6', 'javascript', 'js', 0, 0, 0)");
        Map<String, Object> good = new LinkedHashMap<>();
        good.put("name", "场景E2");
        good.put("engine", "k6");
        good.put("scripts", List.of());
        assertEquals(0, codeOf(new PerfSceneHandler().handle(ctx("POST", null, good))),
                "真引擎 → 通过");
    }

    /**
     * **资源池必须是真池**（S-234 P0）。
     *
     * <p>此前填不存在的池 id，场景**保存成功**；而执行时 {@code execution.candidates} 的池分支
     * 永远匹配不上 ⇒ <b>那个作业谁都领不到，永久 PENDING</b>——静默到没人查。</p>
     */
    @Test
    void poolValidatedOnSave() {
        Map<String, Object> bogus = new LinkedHashMap<>();
        bogus.put("name", "场景P1");
        bogus.put("poolId", 999999);
        bogus.put("scripts", List.of());
        assertEquals(1004, codeOf(new PerfSceneHandler().handle(ctx("POST", null, bogus))),
                "填不存在的池 → 1004（不再存进去让作业永久 PENDING）");

        // 本项目的池（P5/S-215 合并后 = ops_pool 的 TYPE 档、PERF 域）：project_id / work_type / domains
        db.execute("insert into ops_pool (name, domains, node_kind, scope, project_id, work_type) values (?, 'PERF', 'EXECUTOR', 'TYPE', ?, ?)",
                List.of("实验室", PROJECT, TYPE));
        long poolId = db.one("select id from ops_pool where name = ?", List.of("实验室")) == null
                ? 0L : ((Number) db.one("select id from ops_pool where name = ?",
                List.of("实验室")).get("id")).longValue();
        Map<String, Object> good = new LinkedHashMap<>();
        good.put("name", "场景P2");
        good.put("poolId", poolId);
        good.put("scripts", List.of());
        assertEquals(0, codeOf(new PerfSceneHandler().handle(ctx("POST", null, good))), "真池 → 通过");
    }

    /**
     * **空引擎 / 空池不算错**（S-234 P0）——「就近继承」是既有语义，只有「填了却不存在」才是错。
     */
    @Test
    void emptyEngineAndPoolMeanInheritAndAreAllowed() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "场景I1");
        body.put("scripts", List.of());
        assertEquals(0, codeOf(new PerfSceneHandler().handle(ctx("POST", null, body))),
                "不填引擎与池 → 通过（继承编排默认）");
    }
}
